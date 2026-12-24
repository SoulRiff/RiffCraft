package dev.riffcraft.jam.record;

import dev.riffcraft.jam.client.FakeOutputDevice;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.song.Song;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 端到端：节拍器走混音总线的共享时钟，OpenAL 式输出（每 30 ms 一串 3 块 + 0～8 ms 调度抖动、冷启动一口气排满），
 * 预备拍中途 ClockSync 估计跳 5 ms。录音者在听到每个咔嗒的那一刻拨弦，吉他声 12 ms 后进 tap；
 * 走真实的 tap → TrackRecorder 路径，录下的第一个起音必须落在网格上 ±5 ms（240 样本）。
 */
class SharedClockTakeTest {
    static final double PERIOD = 1e9 / 48000;
    static final Song SONG = Song.create(new UUID(1, 1), new UUID(0, 1));   // 120 BPM

    /** 预备拍开头 0.5 s 处 ClockSync 跳 +5 ms：起音落在网格上 ±1 ms（48 样本）。 */
    @Test void takeLandsOnGridThroughSharedBus() {
        for (long seed = 1; seed <= 4; seed++) {
            int onset = recordTake(seed, 5_000_000L, 500_000_000L);
            assertTrue(Math.abs(onset) <= 48, "seed " + seed + ": first onset at " + onset + " samples");
        }
    }

    /**
     * 录音开始前约 1 s ClockSync 跳 +20 ms：总线时间线要几秒才平滑追上，这段时间里"块时刻 → 出声"跟着变；
     * 录音冻结时读到的咔嗒到耳朵延迟必须是当下的，起音仍在 ±48 样本内。
     */
    @Test void takeLandsOnGridAfterLateClockStep() {
        for (long seed = 1; seed <= 4; seed++) {
            int onset = recordTake(seed, 20_000_000L, 1_000_000_000L);
            assertTrue(Math.abs(onset) <= 48, "seed " + seed + ": first onset at " + onset + " samples");
        }
    }

    /** 返回录下的第一个起音（样本，相对录音起点）。stepNanos：armAt + stepAfterArm 时 ClockSync 的估计跳多少。 */
    static int recordTake(long seed, long stepNanos, long stepAfterArm) {
        Random rnd = new Random(seed);
        long[] now = {1_000_000_000L};
        long[] offset = {123_456_000_000L};
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        bus.setServerClock(() -> now[0] + offset[0]);
        bus.setListener(new RemoteMix.Listener(0, 0, 0, 0f, 0f, 1f));
        FakeOutputDevice dev = new FakeOutputDevice(bus, 48_000.0, 12_000_000L, 5);
        Metronome m = Metronome.onBus(bus);
        List<float[]> pcm = new ArrayList<>();
        List<CustomPacketPayload> sent = new ArrayList<>();
        TrackRecorder rec = new TrackRecorder(() -> now[0], n -> n + offset[0], () -> 12.0, m::clickToEarMs,
                () -> (frame, out) -> { pcm.add(frame.clone()); Arrays.fill(out, 0, 10, (byte) 1); return 10; },
                sent::add, false);
        // 听到的咔嗒（真实纳秒）：咔嗒第 0 个样本是 sin(0) = 0，起点 = 第一个非零样本 − 1
        List<Long> heard = new ArrayList<>();
        float[] prev = {0f};
        bus.setSourceTap((src, block, frames, has) -> {
            if (src != m) return;
            for (int k = 0; k < frames; k++) {
                float v = has ? block[k] : 0f;
                if (v != 0f && prev[0] == 0f) heard.add(dev.heardAt(dev.blockFrame + k - 1));
                prev[0] = v;
            }
        });
        long t0 = now[0];
        long armAt = t0 + 1_000_000_000L;   // 设备先跑 1 秒
        long nextPump = t0, pumpBase = t0;
        long tapT0 = t0;
        long tapIdx = 0;
        float[] buf = new float[240];
        boolean armed = false, stepped = false;
        for (long t = t0; t < t0 + 10_000_000_000L; t += 1_000_000L) {
            now[0] = t;
            if (!armed && t >= armAt) {
                long startMs = Math.floorDiv(t + offset[0], 1_000_000L) + 2000;   // 1 小节预备拍
                rec.arm(BlockPos.ZERO, startMs, 48_000);
                m.start(Metronome.Schedule.of(SONG, startMs));   // 主线程在两次 pump 之间开：对齐在一串的第一块
                bus.add(m);
                armed = true;
            }
            if (!stepped && t >= armAt + stepAfterArm) {   // 预备拍中途 ClockSync 的估计跳一下
                offset[0] += stepNanos;
                stepped = true;
            }
            if (t >= nextPump) {
                dev.pump(t);
                pumpBase += 30_000_000L;
                nextPump = pumpBase + (long) (rnd.nextDouble() * 8_000_000);
            }
            if (t >= tapT0 + Math.round((tapIdx + 240) * PERIOD)) {   // 引擎每 5 ms 送一块进 tap（块起点的时刻做锚点）
                now[0] = tapT0 + Math.round(tapIdx * PERIOD);
                for (int i = 0; i < 240; i++) buf[i] = guitar(tapT0 + (tapIdx + i) * PERIOD, heard);
                rec.tap().onBlock(buf, 240, 1f, 1f, 48000f);
                tapIdx += 240;
                now[0] = t;
                rec.tick(t / 1_000_000L, t + offset[0]);
                if (rec.encoded()) break;
            }
        }
        assertTrue(rec.encoded(), "take finished");
        float[] take = new float[pcm.size() * TrackRecorder.FRAME];
        for (int i = 0; i < pcm.size(); i++) System.arraycopy(pcm.get(i), 0, take, i * TrackRecorder.FRAME, TrackRecorder.FRAME);
        for (int i = 0; i < take.length; i++) if (Math.abs(take[i]) > 0.1f) return i;
        return Integer.MIN_VALUE;
    }

    /** 拨弦在听到咔嗒的那一刻，吉他声 12 ms 后进 tap，响 4 ms。 */
    private static float guitar(double tapNanos, List<Long> heard) {
        for (long h : heard) {
            double d = tapNanos - h - 12_000_000.0;
            if (d >= 0 && d < 4_000_000.0) return 0.9f;
        }
        return 0f;
    }
}
