package dev.riffcraft.jam.play;

import com.sun.management.ThreadMXBean;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.client.SpeakerRoute;
import dev.riffcraft.jam.clock.ClockSync;
import dev.riffcraft.jam.codec.OpusCodec;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.net.SongPayloads.TrackDataBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackDataChunk;
import dev.riffcraft.jam.record.Metronome;
import dev.riffcraft.jam.song.OpusTrackFile;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TimelineFrame;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static dev.riffcraft.jam.play.PlaybackFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class SongPlaybackTest {

    // ---------------- 增益：独奏 / 静音

    @Test void soloSilencesOthers() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false), meta(b, sha(2), 1f, false, false)));
        r.pb.update(s, 0);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        r.pb.attach(b, constant(sha(2), 0.25f, 96_000));
        assertEquals(0.5f, r.pb.trackSample(a, 100), 1e-6);
        assertEquals(0.25f, r.pb.trackSample(b, 100), 1e-6);
        for (int i = 0; i < 3; i++) r.block();
        assertEquals(0.25f, r.of(b)[BLOCK - 1], 1e-6);

        r.pb.update(s.withTracks(List.of(meta(a, sha(1), 1f, false, true), meta(b, sha(2), 1f, false, false))), 0);
        assertEquals(0.5f, r.pb.trackSample(a, 100), 1e-6, "soloed track keeps playing");
        assertEquals(0f, r.pb.trackSample(b, 100), 0f, "others are silenced");
        r.block();   // 下一块里就生效：5 ms 过渡后归零
        float[] bb = r.of(b);
        assertTrue(bb[0] > 0.2f, "ramp starts from the old gain, no click");
        for (int i = SongPlayback.RAMP_SAMPLES; i < BLOCK; i++) assertEquals(0f, bb[i], 0f, "silent after the ramp at " + i);
        for (int i = 0; i < BLOCK; i++) assertEquals(0.5f, r.of(a)[i], 1e-6);
        r.block();
        assertFalse(r.has(b), "fully silent block reports no sound");
    }

    @Test void muteSilences() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s, 0);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        r.block();
        r.pb.update(s.withTracks(List.of(meta(a, sha(1), 1f, true, false))), 0);
        assertEquals(0f, r.pb.trackSample(a, 100), 0f);
        r.block();
        float[] x = r.of(a);
        // 至少 5 ms 的线性过渡：每个样本最多降 0.5/240，第 239 个样本之后为 0
        float prev = 0.5f;
        for (int i = 0; i < SongPlayback.RAMP_SAMPLES; i++) {
            assertTrue(prev - x[i] <= 0.5f / SongPlayback.RAMP_SAMPLES + 1e-6, "step too large at " + i);
            assertTrue(x[i] <= prev + 1e-7);
            prev = x[i];
        }
        assertTrue(x[SongPlayback.RAMP_SAMPLES / 2] > 0.1f, "still ramping at 2.5 ms");
        for (int i = SongPlayback.RAMP_SAMPLES; i < BLOCK; i++) assertEquals(0f, x[i], 0f);
        r.block();
        assertFalse(r.has(a));
        // 取消静音：同样渐入
        r.pb.update(s, 0);
        r.block();
        assertTrue(r.of(a)[0] < 0.01f, "fades in");
        assertEquals(0.5f, r.of(a)[BLOCK - 1], 1e-6);
        // 音量
        r.pb.update(s.withTracks(List.of(meta(a, sha(1), 0.5f, false, false))), 0);
        assertEquals(0.25f, r.pb.trackSample(a, 5), 1e-6);
        r.block();
        assertEquals(0.25f, r.of(a)[BLOCK - 1], 1e-6);
    }

    // ---------------- 播放状态：停、回到开头、预备拍

    /** STOP：下一块里 5 ms 淡出到 0（不硬切），之后不出声；下一次 update 才从总线上拿掉。 */
    @Test void stopFadesOutThenLeavesTheBus() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 1000, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s, 0);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        assertTrue(r.bus.hasProjectionSource());
        r.block();
        r.pb.update(s.withStartedAt(-1), 0);
        assertEquals(1, r.bus.sources().length, "still on the bus for the fade-out");
        r.block();
        assertTrue(r.has(a));
        float[] x = r.of(a);
        assertTrue(x[0] > 0.49f, "fade starts from the playing level");
        for (int i = 1; i < SongPlayback.RAMP_SAMPLES; i++) {
            assertTrue(x[i] <= x[i - 1] + 1e-7, "monotonic fade at " + i);
            assertTrue(x[i - 1] - x[i] <= 0.5f / SongPlayback.RAMP_SAMPLES + 1e-6, "no step at " + i);
        }
        for (int i = SongPlayback.RAMP_SAMPLES; i < BLOCK; i++) assertEquals(0f, x[i], 0f, "silent after the fade at " + i);
        r.block();
        assertFalse(r.has(a), "silent after the fade");
        r.pb.update(s.withStartedAt(-1), 0);
        assertEquals(0, r.bus.sources().length, "stopped songs do not hold the output device open");
        List<SongPlayback.ProjectionState> ps = r.pb.projections(r.clk.serverMs());
        assertEquals(1, ps.size());
        assertFalse(ps.get(0).frame().playing(), "idle pose while stopped");
    }

    /** 歌已经在放（PLAY 的状态晚到、走近了才建回放）：从 loop 中间开始出声时 5 ms 淡入。 */
    @Test void startingMidLoopFadesIn() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        r.pb.update(song(r.pb.songId(), r.clk.serverMs() - 700, List.of(meta(a, sha(1), 1f, false, false))), 0);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        r.block();
        float[] x = r.of(a);
        assertTrue(x[0] < 0.01f, "starts from silence: " + x[0]);
        for (int i = 1; i < SongPlayback.RAMP_SAMPLES; i++) assertTrue(x[i] - x[i - 1] <= 0.5f / SongPlayback.RAMP_SAMPLES + 1e-6);
        for (int i = SongPlayback.RAMP_SAMPLES; i < BLOCK; i++) assertEquals(0.5f, x[i], 1e-6);
    }

    /** REWIND：旧位置 5 ms 淡出、新位置（loop 0）5 ms 淡入，交叉过渡，没有台阶。 */
    @Test void rewindCrossfadesToLoopZero() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        float[] ramp = new float[96_000];
        for (int i = 0; i < ramp.length; i++) ramp[i] = i / 96_000f;   // 样本值 = loop 位置
        Song s = song(r.pb.songId(), r.clk.serverMs() - 1000, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s, 0);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, ramp, List.of(), new byte[0], ""));
        r.block();
        r.block();
        float lastOld = r.of(a)[BLOCK - 1];
        assertEquals(0.5f + 480 / 96_000f, r.of(a)[0], 5e-4, "1 s into the loop");
        r.pb.update(s.withStartedAt(r.clk.serverMs()), 0);   // REWIND：新的开始时刻 = 现在
        r.block();
        float[] x = r.of(a);
        assertEquals(lastOld, x[0], 0.01f, "no step at the block boundary");
        for (int i = 1; i < BLOCK; i++) assertTrue(Math.abs(x[i] - x[i - 1]) < 0.01f, "no step at " + i);
        assertEquals(300 / 96_000f, x[300], 5e-4, "back at loop position 0 after the crossfade");
    }

    /** 录音预备拍：服务器把开始时刻定在将来，已有音轨等到 0 才出声（录音者对着它们叠录）。 */
    @Test void countInStaysSilentUntilStart() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        long start = r.clk.serverMs() + 25;   // 2.5 块之后
        Song s = song(r.pb.songId(), start, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s, 0);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        r.block();
        assertFalse(r.has(a));
        r.block();
        assertFalse(r.has(a));
        r.block();   // 这一块的一半在开始前
        assertTrue(r.has(a));
        float[] x = r.of(a);
        // 这一块开头距开始时刻约 5 ms（240 样本；ClockSync 的毫秒取整补偿让它差不到 1 ms）
        long blockStartNanos = r.clk.now - 10 * MS;
        int expect = (int) Math.round((start * MS - r.sync.serverNowNanos(blockStartNanos)) * 48_000.0 / 1e9);
        assertTrue(expect > 200 && expect < 280, "expect " + expect);
        for (int i = 0; i < expect - 1; i++) assertEquals(0f, x[i], 0f, "silent before the start at " + i);
        for (int i = expect + 1; i < BLOCK; i++) assertEquals(0.5f, x[i], 1e-6, "sounding from the start at " + i);
        assertFalse(r.pb.projections(start - 1).get(0).frame().playing(), "idle pose before the start");
        assertTrue(r.pb.projections(start + 10).get(0).frame().playing());
    }

    // ---------------- 时钟

    /**
     * 同一 loop 位置：听到起音的时刻和姿势里 playing 变 true 的时刻差 < 1 帧（50 ms）。
     * 输出提前量 60 ms：声音混完 60 ms 后才听到，姿势也要按"此刻 − 提前量"取，不能比声音早 60 ms。
     */
    @Test void audioAndTimelineShareClock() {
        Rig r = new Rig();
        r.leadUs = 60_000;
        UUID a = UUID.randomUUID();
        int onset = 26_400;   // 正好在时间线帧上（姿势在起音那一刻翻成 playing），不在块边界上
        float[] pcm = new float[96_000];
        for (int i = onset; i < pcm.length; i++) pcm[i] = 0.5f;
        List<TimelineFrame> tl = new ArrayList<>();
        // 20 Hz 时间线：每 2400 样本一帧，起音之后的帧 playing = true
        for (int p = 0; p < 96_000; p += 2400) tl.add(new TimelineFrame(p, p >= onset, (byte) 0, 0f, 0f, 0f, 0f, Vec3.ZERO));
        long start = r.clk.serverMs() + 7;
        Song s = song(r.pb.songId(), start, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s, 0);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, pcm, tl, new byte[0], ""));
        double audioMs = -1, poseMs = -1;
        for (int i = 0; i < 200 && (audioMs < 0 || poseMs < 0); i++) {
            long nowNanos = r.clk.now;
            if (poseMs < 0 && r.pb.projections(r.clk.serverMs()).get(0).frame().playing()) poseMs = (nowNanos - BASE) / 1e6;
            r.block();
            if (audioMs < 0 && r.has(a)) {
                float[] x = r.of(a);
                for (int k = 0; k < BLOCK; k++) if (x[k] != 0f) { audioMs = (nowNanos - BASE) / 1e6 + 60 + k / 48.0; break; }
            }
        }
        assertTrue(audioMs > 0 && poseMs > 0, "both happen: audio " + audioMs + " pose " + poseMs);
        assertEquals(60_000_000L, r.bus.heardLeadNanos(), 1_000_000);
        assertEquals(audioMs, poseMs, 50.0, "audio onset and timeline playing=true within one 20 Hz frame");
    }

    /**
     * 共享时钟：音轨（起音在 loop 0）和节拍器（第 1 拍）都按总线的块服务器时刻定位。输出线程的调用时刻随机晚 0～8 ms、
     * 一次写 480 或 1440 帧、冷启动一口气排满；音轨从一开始就在放，节拍器 4 秒后才开（两者在不同的块上锚定），
     * 节拍器第 1 拍和音轨第 3 轮的起音仍然相差不超过 1 个样本。
     */
    @Test void trackOnsetAlignsWithMetronomeBeatOneUnderJitter() {
        for (long seed = 1; seed <= 4; seed++) {
            java.util.Random rnd = new java.util.Random(seed);
            Rig r = new Rig();
            r.bus.setSourceTap(null);
            long[] stream = {0}, chunkStart = {0};
            r.bus.add(new RemoteMix.MixSource() {   // 排在最前：记下每块在总线输出流里的起点
                @Override public boolean read(float[] block, int frames) {
                    chunkStart[0] = stream[0];
                    stream[0] += frames;
                    return false;
                }
                @Override public Vec3 position() { return null; }
            });
            UUID a = UUID.randomUUID();
            float[] pcm = new float[96_000];
            for (int i = 0; i < 2000; i++) pcm[i] = 0.5f;   // 起音在 loop 0
            long start = r.clk.serverMs() + 100 + seed * 7;
            r.pb.update(song(r.pb.songId(), start, List.of(meta(a, sha(1), 1f, false, false))), 0);
            r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, pcm, List.of(), new byte[0], ""));
            RemoteMix.MixSource track = r.pb.source(a);
            Metronome m = Metronome.onBus(r.bus);   // 和 RecordClient 一样
            List<Long> trackOnsets = new ArrayList<>();
            long[] click = {-1};
            float[] prevTrack = {0f};
            r.bus.setSourceTap((src, block, frames, has) -> {
                if (src == track) {
                    for (int k = 0; k < frames; k++) {
                        float v = has ? block[k] : 0f;
                        if (v != 0f && prevTrack[0] == 0f) trackOnsets.add(chunkStart[0] + k);
                        prevTrack[0] = v;
                    }
                } else if (src == m && has && click[0] < 0) {
                    // 咔嗒第 0 个样本是 sin(0) = 0，第一个非零样本在拍点后 1 个样本
                    for (int k = 0; k < frames; k++) if (block[k] != 0f) { click[0] = chunkStart[0] + k - 1; break; }
                }
            });
            // OpenAL / WASAPI 式输出：每 30 ms 抽一次、再晚 0～8 ms，冷启动一口气排满；单数种子一次写 480 帧，双数 1440 帧
            dev.riffcraft.jam.client.FakeOutputDevice dev = new dev.riffcraft.jam.client.FakeOutputDevice(r.bus, 48_000.0, 20_000_000L, 6);
            dev.writeFrames = seed % 2 == 0 ? 1440 : 480;
            long pumpBase = r.clk.now;
            boolean started = false;
            while (click[0] < 0 && dev.mixedFrames() < 48_000 * 12) {
                if (!started && dev.mixedFrames() >= 48_000 * 3) {   // 主线程在两次 pump 之间开节拍器：第 3 轮（start + 2 个 loop）
                    m.start(new Metronome.Schedule(start + 2 * 2000, 60.0 * 48_000 / 120, 0, 4));
                    r.bus.add(m);
                    started = true;
                }
                r.clk.now = pumpBase + (long) (rnd.nextDouble() * 8 * MS);
                dev.pump(r.clk.now);
                pumpBase += 30 * MS;
            }
            assertTrue(click[0] >= 0, "click sounded");
            long nearest = Long.MAX_VALUE;
            for (long t : trackOnsets) if (Math.abs(t - click[0]) < Math.abs(nearest)) nearest = t - click[0];
            assertTrue(trackOnsets.size() >= 3, "track looped: " + trackOnsets);
            assertTrue(Math.abs(nearest) <= 1, "seed " + seed + ": click " + click[0] + " vs track onsets " + trackOnsets);
        }
    }

    // ---------------- 端到端：真实的总线路径（OpenAL 式输出设备）

    /** 一台客户端：设备按 ppm 偏快 / 慢，每 30 ms 抽一次（晚 0～jitter ms），冷启动一口气排满。记下每块"听到的时刻 → loop 位置"。 */
    private static List<long[]> playThroughDevice(double ppm, long seed, int seconds, long jitterNanos) {
        java.util.Random rnd = new java.util.Random(seed);
        FakeNanos clk = new FakeNanos();
        ClockSync sync = syncedClock();
        RemoteMix.Bus bus = new RemoteMix.Bus(BLOCK);
        bus.setServerClock(() -> sync.serverNowNanos(clk.now));
        bus.setListener(new RemoteMix.Listener(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 0.5, 0f, 0f, 0f, 1f));
        dev.riffcraft.jam.client.FakeOutputDevice dev =
                new dev.riffcraft.jam.client.FakeOutputDevice(bus, 48_000.0 * (1 + ppm * 1e-6), 20_000_000L, 5);
        SongPlayback pb = new SongPlayback(DESK, UUID.randomUUID(), sync, bus);
        UUID a = UUID.randomUUID();
        float[] ramp = new float[96_000];
        for (int i = 0; i < ramp.length; i++) ramp[i] = (i + 1) / 96_000f;   // 样本值 = loop 位置 + 1（不为 0）
        long serverStart = Math.floorDiv(BASE + OFFSET, MS) + 100;
        pb.update(song(pb.songId(), serverStart, List.of(meta(a, sha(1), 1f, false, false))), 0);
        pb.attach(a, new TrackCache.Decoded(sha(1), 0, ramp, List.of(), new byte[0], ""));
        RemoteMix.MixSource src = pb.source(a);
        List<long[]> heard = new ArrayList<>();   // (听到的真实纳秒, loop 位置)
        bus.setSourceTap((s, block, frames, has) -> {
            if (s != src || !has || block[BLOCK - 1] == 0f) return;
            heard.add(new long[]{dev.heardAt(dev.blockFrame + BLOCK - 1), Math.round(block[BLOCK - 1] * 96_000) - 1});
        });
        long pumpBase = BASE;
        for (long k = 0; k < seconds * 1000L / 30; k++) {
            clk.now = pumpBase + (long) (rnd.nextDouble() * jitterNanos);
            dev.pump(clk.now);
            pumpBase += 30_000_000L;
        }
        return heard;
    }

    /** 某一真实时刻听到的 loop 位置（按最近一块插值，不取模）。 */
    private static double positionHeardAt(List<long[]> heard, long t, long[] unwrapped) {
        int lo = 0, hi = heard.size() - 1;
        while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (heard.get(mid)[0] <= t) lo = mid; else hi = mid; }
        return unwrapped[lo] + (t - heard.get(lo)[0]) * 48_000.0 / 1e9;
    }

    private static long[] unwrap(List<long[]> heard) {
        long[] u = new long[heard.size()];
        long add = 0;
        for (int i = 0; i < u.length; i++) {
            if (i > 0 && heard.get(i)[1] < heard.get(i - 1)[1]) add += 96_000;
            u[i] = heard.get(i)[1] + add;
        }
        return u;
    }

    /**
     * Review Focus 2（真实总线路径）：两台客户端的声卡分别比服务器快 / 慢 100 ppm、调用抖动 0～6 ms，放 10 分钟：
     * 同一真实时刻两边听到的 loop 位置差 < 10 ms（480 样本），而且每块之间没有跳变。
     */
    @Test void twoDriftingClientsStayAligned() {
        List<long[]> fast = playThroughDevice(+100, 1, 600, 6 * MS), slow = playThroughDevice(-100, 2, 600, 6 * MS);
        long[] uf = unwrap(fast), us = unwrap(slow);
        for (List<long[]> h : List.of(fast, slow)) {
            long[] u = h == fast ? uf : us;
            for (int i = 1; i < u.length; i++) {
                long step = u[i] - u[i - 1];
                assertTrue(Math.abs(step - BLOCK) <= 3, "jump of " + (step - BLOCK) + " samples at block " + i);
            }
        }
        long t0 = Math.max(fast.get(0)[0], slow.get(0)[0]);
        for (int s = 1; s < 600; s++) {
            long t = t0 + s * 1_000_000_000L;
            double d = positionHeardAt(fast, t, uf) - positionHeardAt(slow, t, us);
            assertTrue(Math.abs(d) < 480, "clients " + d + " samples apart at " + s + " s");
        }
    }

    /** 冷启动一口气排满 + 调用抖动 0～8 ms：音轨每块都接着上一块往下放，从不重复、不跳。 */
    @Test void coldPrefillNeverRepeatsTrackContent() {
        for (long seed = 1; seed <= 3; seed++) {
            List<long[]> heard = playThroughDevice(0, seed, 5, 8 * MS);
            long[] u = unwrap(heard);
            assertTrue(u.length > 100);
            for (int i = 1; i < u.length; i++) assertEquals(BLOCK, u[i] - u[i - 1], "seed " + seed + " block " + i);
        }
    }

    @Test void readAllocatesZero() {
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        long tid = Thread.currentThread().getId();
        Rig r = new Rig();
        r.bus.setSourceTap(null);
        List<TrackMeta> metas = new ArrayList<>();
        for (int i = 0; i < 8; i++) metas.add(meta(UUID.randomUUID(), sha(i + 1), 0.8f, i == 3, false));
        Song s = song(r.pb.songId(), r.clk.serverMs() - 500, metas);
        r.pb.update(s, 0);
        for (int i = 0; i < 8; i++) r.pb.attach(metas.get(i).id(), constant(sha(i + 1), 0.1f, 96_000));
        RemoteMix.MixSource src = r.pb.source(metas.get(0).id());
        float[] block = new float[BLOCK];
        for (int i = 0; i < 20_000; i++) { r.bus.mix(r.out, BLOCK); src.read(block, BLOCK); r.clk.now += 10 * MS; }
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 20_000; i++) { r.bus.mix(r.out, BLOCK); src.read(block, BLOCK); r.clk.now += 10 * MS; }
        long used = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(used <= 1024, "allocated " + used + " bytes");
    }

    // ---------------- 电平表（录音台模型上跟着本机听到的混音跳）

    private static TrackCache.Decoded sine(String sha, float amp, int samples) {
        float[] pcm = new float[samples];
        for (int i = 0; i < samples; i++) pcm[i] = amp * (float) Math.sin(2 * Math.PI * 440 * i / Song.SAMPLE_RATE);
        return new TrackCache.Decoded(sha, 0, pcm, List.of(new TimelineFrame(0, true, (byte) 5, 0.3f, 10f, 0f, 10f, Vec3.ZERO)),
                new byte[]{1, 2, 3}, "tex");
    }

    @Test void meterFollowsMixLevel() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 0.5f, false, false),
                meta(b, sha(2), 1f, false, false), meta(c, sha(3), 1f, false, false)));
        assertEquals(0f, r.pb.meter(0), 0f, "no data yet");
        r.pb.update(s, 0);
        r.pb.attach(a, sine(sha(1), 1f, 96_000));
        r.pb.attach(b, sine(sha(2), 1f, 96_000));
        r.pb.attach(c, sine(sha(3), 1f, 96_000));
        for (int i = 0; i < 10; i++) r.block();   // 100 ms
        assertEquals(0.5f, r.pb.meter(0), 0.02f, "peak of the gained block");
        assertEquals(1f, r.pb.meter(1), 0.02f);
        assertEquals(0f, r.pb.meter(3), 0f, "no such track");
        assertEquals(0f, r.pb.meter(-1), 0f);
        assertTrue(r.pb.masterMeter() <= 1f, "sum is clamped");
        assertEquals(1f, r.pb.masterMeter(), 1e-6);

        r.pb.update(s.withTracks(List.of(meta(a, sha(1), 0.5f, true, false), meta(b, sha(2), 1f, true, false),
                meta(c, sha(3), 1f, true, false))), 0);
        for (int i = 0; i < 30; i++) r.block();   // 300 ms
        assertTrue(r.pb.meter(0) < 0.05f, "falls after mute: " + r.pb.meter(0));
        assertTrue(r.pb.masterMeter() < 0.05f);

        r.pb.update(s, 0);
        for (int i = 0; i < 10; i++) r.block();
        assertTrue(r.pb.meter(0) > 0.4f);
        r.pb.setHot(false);
        assertEquals(0f, r.pb.meter(0), 0f, "cold desks show nothing");
        assertEquals(0f, r.pb.masterMeter(), 0f);
    }

    @Test void meterIsZeroWhenStopped() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s, 0);
        r.pb.attach(a, sine(sha(1), 1f, 96_000));
        for (int i = 0; i < 5; i++) r.block();
        assertTrue(r.pb.meter(0) > 0.9f);
        r.pb.update(s.withStartedAt(-1), 0);
        assertEquals(0f, r.pb.meter(0), 0f, "stopped: the source leaves the bus, the meter must not freeze");
        assertEquals(0f, r.pb.masterMeter(), 0f);
        r.block();
        r.pb.update(s.withStartedAt(r.clk.serverMs() + 1000), 0);
        assertEquals(0f, r.pb.meter(0), 0f, "restarted: no stale peak from before the stop");
        assertEquals(0f, r.pb.masterMeter(), 0f);
    }

    @Test void meterNoAllocation() {
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        long tid = Thread.currentThread().getId();
        Rig r = new Rig();
        r.bus.setSourceTap(null);
        List<TrackMeta> metas = new ArrayList<>();
        for (int i = 0; i < 4; i++) metas.add(meta(UUID.randomUUID(), sha(i + 1), 0.8f, false, false));
        r.pb.update(song(r.pb.songId(), r.clk.serverMs() - 500, metas), 0);
        for (int i = 0; i < 4; i++) r.pb.attach(metas.get(i).id(), sine(sha(i + 1), 0.5f, 96_000));
        float sink = 0;
        for (int i = 0; i < 1000; i++) { r.bus.mix(r.out, BLOCK); sink += r.pb.meter(i % 4) + r.pb.masterMeter(); r.clk.now += 10 * MS; }
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 1000; i++) { r.bus.mix(r.out, BLOCK); sink += r.pb.meter(i % 4) + r.pb.masterMeter(); r.clk.now += 10 * MS; }
        long used = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(sink > 0);
        assertTrue(used <= 1024, "allocated " + used + " bytes");
    }

    // ---------------- 投影

    /** 投影站在录音者录音时站的地方：录音台底面中心 + TrackMeta.offset，再加上时间线帧里的移动；声音在 录音台 + offset 处。 */
    @Test void projectionStandsWhereRecorderStood() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Vec3 offA = new Vec3(1.5, 0, -2.25), offB = new Vec3(-3, 0.5, 1);
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false, offA).withOffset(offA, 30f),
                meta(b, sha(2), 1f, false, false, offB)));
        r.pb.update(s, 0);
        Vec3 frameMove = new Vec3(0.25, 0, -0.125);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, new float[96_000],
                List.of(new TimelineFrame(0, true, (byte) 0, 0f, 30f, 5f, 28f, frameMove)), new byte[0], ""));
        r.pb.attach(b, constant(sha(2), 0.5f, 96_000));
        Vec3 desk = new Vec3(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 0.5);
        List<SongPlayback.ProjectionState> ps = r.pb.projections(r.clk.serverMs());
        assertEquals(2, ps.size());
        assertEquals(desk.add(offA).add(frameMove), ps.get(0).worldPos(), "desk + meta offset + frame movement");
        assertEquals(desk.add(offB), ps.get(1).worldPos());
        assertEquals(desk.add(offA), r.pb.source(a).position(), "audio at the recorder's spot");
        assertEquals(desk.add(offB), r.pb.source(b).position());
        assertEquals(30f, ps.get(0).meta().yaw(), 0f, "yaw from the track meta");
        assertEquals(30f, ps.get(0).frame().yaw(), 0f, "and per-frame yaw from the timeline");
        // 停着：空闲姿势，站在录音台 + offset（不含帧移动）
        r.pb.update(s.withStartedAt(-1), 0);
        assertEquals(desk.add(offA).add(frameMove), r.pb.projections(r.clk.serverMs()).get(0).worldPos(),
                "idle pose keeps the first frame's position");
    }

    /** 投影边弹边走：声源位置跟着当前帧的世界坐标（和投影用的同一个），由主线程每 tick 更新。 */
    @Test void soundFollowsWalkingProjection() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Vec3 off = new Vec3(1, 0, -2);
        long start = r.clk.serverMs();
        r.pb.update(song(r.pb.songId(), start, List.of(meta(a, sha(1), 1f, false, false, off))), 0);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, new float[96_000], List.of(
                new TimelineFrame(0, true, (byte) 0, 0f, 0f, 0f, 0f, Vec3.ZERO),
                new TimelineFrame(48_000, true, (byte) 0, 0f, 0f, 0f, 0f, new Vec3(4, 0, 0))), new byte[0], ""));
        Vec3 desk = new Vec3(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 0.5);
        r.pb.updateSoundPositions(start + 500);   // 走到一半
        Vec3 heard = r.pb.source(a).position();
        assertEquals(desk.add(off).add(2, 0, 0), heard, "sound at the walking projection");
        assertEquals(r.pb.projections(start + 500).get(0).worldPos(), heard, "same position the projection uses");
        r.pb.updateSoundPositions(start + 1000);
        assertEquals(desk.add(off).add(4, 0, 0), r.pb.source(a).position());
    }

    @Test void projectionsCarrySkinAndFrame() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false), meta(b, sha(2), 1f, false, false)));
        r.pb.update(s, 0);
        r.pb.attach(b, constant(sha(2), 0.5f, 96_000));
        assertFalse(r.pb.attach(a, constant(sha(9), 0.5f, 96_000)), "wrong hash is not attached");
        List<SongPlayback.ProjectionState> ps = r.pb.projections(r.clk.serverMs());
        assertEquals(1, ps.size(), "only tracks whose data is present");
        SongPlayback.ProjectionState p = ps.get(0);
        assertEquals(b, p.meta().id());
        assertArrayEquals(new byte[]{1, 2, 3}, p.meta().skinPng(), "skin from TrackDataBegin is kept for rendering");
        assertEquals("tex", p.meta().skinTextures());
        assertTrue(p.frame().playing());
    }

    // ---------------- 唱机：投影绕唱机转 yawDelta（Review Focus 3）

    /**
     * Review Focus 3：录音台朝北、唱机朝东（差 90）。录音者站在台前 (0,0,−2)、某帧往右走了 (0.5,0,0)、面朝南（yaw 0）
     * → 投影站在唱机东侧：唱机底面中心 + (2,0,0) + (0,0,0.5)，面朝西（yaw 90）。
     */
    @Test void playerProjectionRotated() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        r.pb.update(song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false, new Vec3(0, 0, -2)))), 90);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, new float[96_000],
                List.of(new TimelineFrame(0, true, (byte) 0, 0f, 0f, 3f, 0f, new Vec3(0.5, 0, 0))), new byte[0], ""));
        Vec3 player = new Vec3(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 0.5);
        SongPlayback.ProjectionState p = r.pb.projections(r.clk.serverMs()).get(0);
        assertEquals(player.add(2, 0, 0).add(0, 0, 0.5), p.worldPos());
        assertEquals(90f, p.frame().yaw(), 0f, "faces west");
        assertEquals(90f, p.frame().bodyYaw(), 0f, "body turns with the head");
        assertEquals(3f, p.frame().pitch(), 0f, "pitch untouched");
        assertEquals(new Vec3(0, 0, 0.5), p.frame().offset(), "the frame's own walk is rotated too");
    }

    /** Review Focus 3：声源在转过之后的投影脚下（和 projections 同一个坐标），走动也按转过的方向走。 */
    @Test void soundPositionMatchesRotatedProjection() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        long start = r.clk.serverMs();
        r.pb.update(song(r.pb.songId(), start, List.of(meta(a, sha(1), 1f, false, false, new Vec3(1, 0, -2)))), 90);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, new float[96_000], List.of(
                new TimelineFrame(0, true, (byte) 0, 0f, 0f, 0f, 0f, Vec3.ZERO),
                new TimelineFrame(48_000, true, (byte) 0, 0f, 0f, 0f, 0f, new Vec3(4, 0, 0))), new byte[0], ""));
        Vec3 player = new Vec3(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 0.5);
        assertEquals(player.add(2, 0, 1), r.pb.source(a).position(), "before the first update: the rotated recorder spot");
        r.pb.updateSoundPositions(start + 500);   // 走到一半：录音时往 +x 走 2，转过来是往 +z 走 2
        Vec3 heard = r.pb.source(a).position();
        assertEquals(player.add(2, 0, 1).add(0, 0, 2), heard);
        assertEquals(r.pb.projections(start + 500).get(0).worldPos(), heard, "same position the projection uses");
    }

    /** 朝向差 0：和 J2 一样（录音台的投影不转）。 */
    @Test void deltaZeroUnchanged() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Vec3 off = new Vec3(1.5, 0, -2.25), move = new Vec3(0.25, 0, -0.125);
        r.pb.update(song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false, off))), 0);
        TimelineFrame f = new TimelineFrame(0, true, (byte) 0, 0f, 0f, 5f, 28f, move);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, new float[96_000], List.of(f), new byte[0], ""));
        Vec3 desk = new Vec3(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 0.5);
        SongPlayback.ProjectionState p = r.pb.projections(r.clk.serverMs()).get(0);
        assertEquals(desk.add(off).add(move), p.worldPos());
        assertEquals(f, p.frame(), "frame untouched");
        assertEquals(desk.add(off), r.pb.source(a).position());
        assertEquals(0, r.pb.yawDelta());
    }

    /** 录音台转向键改了 meta.yaw：投影的朝向和偏移绕站位转过去；没改过（meta.yaw = 录出来的朝向）原样不动。 */
    @Test void deskTurnKeyRotatesProjectionAroundItsSpot() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Vec3 off = new Vec3(1, 0, -2), move = new Vec3(1, 0, 0);
        TimelineFrame f = new TimelineFrame(0, true, (byte) 0, 0f, 10f, 5f, 8f, move);
        TrackMeta recorded = meta(a, sha(1), 1f, false, false, off).withOffset(off, 10f);
        r.pb.update(song(r.pb.songId(), r.clk.serverMs() - 100, List.of(recorded)), 0);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, new float[96_000], List.of(f), new byte[0], ""));
        assertEquals(f, r.pb.projections(r.clk.serverMs()).get(0).frame(), "untouched song looks the same");
        r.pb.update(song(r.pb.songId(), r.clk.serverMs() - 100, List.of(recorded.withOffset(off, 40f))), 0);   // 转了 2 下 15°
        TimelineFrame turned = r.pb.projections(r.clk.serverMs()).get(0).frame();
        assertEquals(40f, turned.yaw(), 1e-4);
        assertEquals(38f, turned.bodyYaw(), 1e-4);
        assertEquals(Math.cos(Math.toRadians(30)), turned.offset().x, 1e-6, "frame movement turns with it");
    }

    // ---------------- 下载与生命周期（SongPlaybacks）


    @Test void requestsOnlyMissingTracks() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID();
        List<TrackMeta> ts = new ArrayList<>();
        for (int i = 0; i < 4; i++) ts.add(meta(UUID.randomUUID(), sha(i + 1), 1f, false, false));
        g.cache.put(song, constant(sha(1), 0.5f, 96_000));   // 第 1 条已经在缓存里
        SongState st = state(song(song, 5, ts));
        g.tick(NEAR, st);
        assertEquals(List.of(ts.get(1).id(), ts.get(2).id()), g.requested(), "cached track not requested; at most 2 at once");
        assertEquals(0.5f, g.m.get(DESK).trackSample(ts.get(0).id(), 10), 1e-6, "cached track attached without download");
        g.nowMs += 50;
        g.tick(NEAR, st);
        assertEquals(2, g.requested().size(), "no duplicate requests while in flight");
        // 一条下载完成后，空出的名额给第 4 条
        Transfer x = Transfer.make(ts.get(1), 440);
        TrackMeta t1 = x.meta(ts.get(1).id());
        ts.set(1, t1);
        st = state(song(song, 5, ts));
        g.m.clear();
        g.sent.clear();
        g.tick(NEAR, st);
        assertEquals(List.of(ts.get(1).id(), ts.get(2).id()), g.requested());
        x.deliver(g.m, song, t1.id(), g.nowMs);
        g.nowMs += 50;
        g.tick(NEAR, st);
        assertEquals(List.of(ts.get(1).id(), ts.get(2).id(), ts.get(3).id()), g.requested());
        assertNotEquals(0f, maxAbs(g.m.get(DESK), t1.id()), "downloaded track decoded and attached");
    }

    private static float maxAbs(SongPlayback pb, UUID track) {
        float m = 0;
        for (int i = 0; i < 96_000; i += 7) m = Math.max(m, Math.abs(pb.trackSample(track, i)));
        return m;
    }

    /** 一条真实的传输数据：Opus 编码的正弦 ++ 时间线。 */
    private record Transfer(byte[] bytes, int timelineLength, String sha) {
        static Transfer make(TrackMeta m, double hz) { return make(m, hz, 96_000); }

        static Transfer make(TrackMeta m, double hz, int samples) {
            OpusCodec.Encoder enc = OpusCodec.encoder(96_000);
            List<byte[]> frames = new ArrayList<>();
            float[] pcm = new float[OpusCodec.FRAME];
            byte[] out = new byte[OpusCodec.MAX_PACKET];
            for (int f = 0; f < samples / OpusCodec.FRAME; f++) {
                for (int i = 0; i < pcm.length; i++) pcm[i] = (float) (0.4 * Math.sin(2 * Math.PI * hz * (f * pcm.length + i) / 48_000));
                int n = enc.encode(pcm, out);
                frames.add(java.util.Arrays.copyOf(out, n));
            }
            byte[] opus = new OpusTrackFile(0, frames).encode();
            byte[] tl = Timeline.encode(List.of(new TimelineFrame(0, true, (byte) 3, 0f, 0f, 0f, 0f, Vec3.ZERO)));
            byte[] all = new byte[opus.length + tl.length];
            System.arraycopy(opus, 0, all, 0, opus.length);
            System.arraycopy(tl, 0, all, opus.length, tl.length);
            return new Transfer(all, tl.length, ChunkAssembler.sha256Hex(all));
        }

        List<byte[]> chunks() { return SongPayloads.split(bytes, SongPayloads.CHUNK_BYTES); }

        /** 和这条传输对得上的元数据（哈希、总字节、样本数）。 */
        TrackMeta meta(UUID id) { return meta(id, bytes.length, 96_000); }

        TrackMeta meta(UUID id, int totalBytes, int samples) {
            return new TrackMeta(id, UUID.randomUUID(), "p", sha, totalBytes, samples, 1f, false, false,
                    new Vec3(0, 0, -3), 25f, "", 0, -1, true, new byte[0], "", false);
        }

        TrackDataBegin begin(UUID song, UUID track, String claimedSha) {
            return new TrackDataBegin(song, track, bytes.length, chunks().size(), claimedSha, timelineLength,
                    new byte[]{9, 8}, "skin");
        }

        void deliver(SongPlaybacks m, UUID song, UUID track, long now) {
            m.onDataBegin(begin(song, track, sha), now);
            List<byte[]> c = chunks();
            for (int i = 0; i < c.size(); i++) m.onDataChunk(new TrackDataChunk(track, i, c.get(i)), now);
        }
    }

    @Test void downloadedTrackKeepsSkinAndPlays() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        TrackMeta t = x.meta(id);
        SongState st = state(song(song, g.clk.serverMs() - 100, List.of(t)));
        g.tick(NEAR, st);
        x.deliver(g.m, song, id, g.nowMs);
        g.tick(NEAR, st);
        SongPlayback pb = g.m.get(DESK);
        List<SongPlayback.ProjectionState> ps = pb.projections(g.clk.serverMs());
        assertEquals(1, ps.size());
        assertArrayEquals(new byte[]{9, 8}, ps.get(0).meta().skinPng());
        assertEquals("skin", ps.get(0).meta().skinTextures());
        assertTrue(maxAbs(pb, id) > 0.2f, "decoded sine is audible");
        assertNotNull(g.cache.get(song, x.sha), "decoded PCM cached under song + sha");
        assertEquals(1, g.bus.sources().length);
    }

    @Test void shaMismatchIsRejected() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        TrackMeta t = x.meta(id);
        SongState st = state(song(song, 5, List.of(t)));
        g.tick(NEAR, st);
        assertEquals(1, g.requested().size());
        // 1) 服务器自报的哈希和 SongState 里的不一致：整条丢掉
        g.m.onDataBegin(x.begin(song, id, sha(77)), g.nowMs);
        assertEquals(0, g.m.inFlight());
        // 2) 自报一致、但数据被改过：拼完后按元数据的哈希校验失败，丢掉
        g.nowMs += SongPlaybacks.RETRY_AFTER_MS + 1;
        g.tick(NEAR, st);
        assertEquals(2, g.requested().size(), "retried after the server's duplicate window");
        g.m.onDataBegin(x.begin(song, id, x.sha), g.nowMs);
        List<byte[]> c = x.chunks();
        for (int i = 0; i < c.size(); i++) {
            byte[] d = c.get(i).clone();
            if (i == 0) d[20] ^= 1;
            g.m.onDataChunk(new TrackDataChunk(id, i, d), g.nowMs);
        }
        g.tick(NEAR, st);
        assertEquals(0f, maxAbs(g.m.get(DESK), id), 0f, "nothing attached");
        assertNull(g.cache.get(song, x.sha));
        assertEquals(0, g.m.inFlight());
        assertEquals(2, g.requested().size(), "no immediate retry");
        // 没请求过的音轨的数据不收
        g.m.onDataBegin(x.begin(song, UUID.randomUUID(), x.sha), g.nowMs);
        assertEquals(0, g.m.inFlight());
    }

    @Test void retriesAfterTimeout() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        SongState st = state(song(song, 5, List.of(meta(id, sha(1), 1f, false, false))));
        g.tick(NEAR, st);
        assertEquals(1, g.requested().size());
        g.nowMs += SongPlaybacks.RETRY_AFTER_MS + 1;   // 过了重复窗口、但还在等
        g.tick(NEAR, st);
        assertEquals(1, g.requested().size(), "still waiting: no second request");
        long t0 = 1_000_000;
        g.nowMs = t0 + SongPlaybacks.TIMEOUT_MS;   // 超时：放弃并重试（已超过 10 秒）
        g.tick(NEAR, st);
        assertEquals(2, g.requested().size());
        assertTrue(SongPlaybacks.TIMEOUT_MS > SongPlaybacks.RETRY_AFTER_MS && SongPlaybacks.RETRY_AFTER_MS > 10_000);
        // 有进展（收到 Begin / 分块）就不算超时
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        UUID id2 = UUID.randomUUID();
        Mgr h = new Mgr();
        TrackMeta t2 = x.meta(id2);
        SongState st2 = state(song(song, 5, List.of(t2)));
        h.tick(NEAR, st2);
        h.nowMs += SongPlaybacks.TIMEOUT_MS - 1000;
        h.m.onDataBegin(x.begin(song, id2, x.sha), h.nowMs);
        h.nowMs += 2000;
        h.tick(NEAR, st2);
        assertEquals(1, h.m.inFlight(), "progress resets the timeout");
        assertEquals(1, h.requested().size());
    }

    /** 解码线程里出了 Error（例如 OOM）：也要交回失败结果，过了重试间隔重新请求、再解一次。 */
    @Test void decodeErrorIsReportedAndRetried() {
        Mgr g = new Mgr();
        int[] calls = {0};
        g.m.decodeWith((bytes, tl, sha, samples, max, skin, tex) -> {
            if (calls[0]++ == 0) throw new OutOfMemoryError("test");
            return SongPlaybacks.decode(bytes, tl, sha, samples, max, skin, tex);
        });
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        TrackMeta t = x.meta(id);
        SongState st = state(song(song, 5, List.of(t)));
        g.tick(NEAR, st);
        assertEquals(1, g.requested().size());
        assertDoesNotThrow(() -> x.deliver(g.m, song, id, g.nowMs));
        g.nowMs += 50;
        g.tick(NEAR, st);
        assertEquals(1, g.requested().size(), "failure holds the retry interval");
        assertEquals(0f, maxAbs(g.m.get(DESK), id));
        g.nowMs += SongPlaybacks.RETRY_AFTER_MS + 1;
        g.tick(NEAR, st);
        assertEquals(2, g.requested().size(), "retried after a decode error");
        x.deliver(g.m, song, id, g.nowMs);
        g.nowMs += 50;
        g.tick(NEAR, st);
        assertNotEquals(0f, maxAbs(g.m.get(DESK), id), "second decode attached");
    }

    /** TrackDataBegin 自报的总字节和 SongState 里的 meta.bytes 不一致：整条丢掉。 */
    @Test void beginWithWrongSizeIsRejected() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        TrackMeta t = x.meta(id, x.bytes.length + 1, 96_000);
        SongState st = state(song(song, 5, List.of(t)));
        g.tick(NEAR, st);
        assertEquals(1, g.m.inFlight());
        g.m.onDataBegin(x.begin(song, id, x.sha), g.nowMs);
        assertEquals(0, g.m.inFlight(), "size differs from the song state");
    }

    /** 元数据的样本数超过这台的每轨上限（maxTrackSeconds × 48000）：不解码。 */
    @Test void tooLongTrackIsNotDecoded() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        int limit = SongLimits.SECONDS_MIN;
        TrackMeta t = x.meta(id, x.bytes.length, limit * 48_000 + 1);   // 比上限多 1 个样本
        SongState st = new SongState(DESK, song(song, 5, List.of(t)), null, RecPhase.IDLE, -1,
                SongLimits.DEFAULTS.maxTracks(), limit, SongLimits.DEFAULTS.maxBytesPerSong());
        g.tick(NEAR, st);
        x.deliver(g.m, song, id, g.nowMs);
        g.tick(NEAR, st);
        assertNull(g.cache.get(song, x.sha), "not decoded");
        assertEquals(0f, maxAbs(g.m.get(DESK), id), 0f);
    }

    /**
     * 超时放弃后重试：旧传输迟到的 Begin / 分块不能把重试搞死（新的 Begin 重新开始；同一序号的分块只收一次，
     * 内容相同时重复的直接丢掉，最后按元数据的哈希校验）。
     */
    @Test void lateChunksFromAbandonedTransferDoNotKillRetry() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440, 20 * 48_000);   // 20 秒：好几块
        TrackMeta t = x.meta(id, x.bytes.length, 20 * 48_000);
        SongState st = state(song(song, 5, List.of(t)));
        g.tick(NEAR, st);
        g.nowMs += SongPlaybacks.TIMEOUT_MS;   // 第一次请求超时，重试
        g.tick(NEAR, st);
        assertEquals(2, g.requested().size());
        List<byte[]> c = x.chunks();
        assertTrue(c.size() >= 2, "needs several chunks: " + c.size());
        int half = c.size() / 2;
        // 旧传输的 Begin 和前一半分块这时才到
        g.m.onDataBegin(x.begin(song, id, x.sha), g.nowMs);
        for (int i = 0; i < half; i++) g.m.onDataChunk(new TrackDataChunk(id, i, c.get(i)), g.nowMs);
        // 新传输的 Begin，旧传输的后一半，新传输的全部
        g.m.onDataBegin(x.begin(song, id, x.sha), g.nowMs);
        for (int i = half; i < c.size(); i++) g.m.onDataChunk(new TrackDataChunk(id, i, c.get(i)), g.nowMs);
        for (int i = 0; i < c.size(); i++) g.m.onDataChunk(new TrackDataChunk(id, i, c.get(i)), g.nowMs);
        g.tick(NEAR, st);
        assertNotNull(g.cache.get(song, x.sha), "retry completed");
        assertTrue(maxAbs(g.m.get(DESK), id) > 0.2f);
    }

    /** 换世界 / 退出时还在解码的结果：之后才解完也丢掉，不进缓存；也不会卡住之后的请求。 */
    @Test void clearDiscardsInFlightDecodes() {
        List<Runnable> jobs = new ArrayList<>();
        Mgr g = new Mgr(jobs::add);
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        TrackMeta t = x.meta(id, x.bytes.length, 96_000);
        SongState st = state(song(song, 5, List.of(t)));
        g.tick(NEAR, st);
        x.deliver(g.m, song, id, g.nowMs);
        assertEquals(1, jobs.size(), "decode queued");
        g.m.clear();
        jobs.remove(0).run();   // 清掉之后才解完
        g.sent.clear();
        g.tick(NEAR, st);
        assertNull(g.cache.get(song, x.sha), "stale result discarded");
        assertEquals(List.of(id), g.requested(), "requested again in the new world");
    }

    @Test void destroyedWhenDeskRemovedOrStale() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        g.cache.put(song, constant(sha(1), 0.5f, 96_000));
        SongState st = state(song(song, g.clk.serverMs(), List.of(meta(id, sha(1), 1f, false, false))));
        g.tick(NEAR, st);
        assertNotNull(g.m.get(DESK));
        assertEquals(1, g.bus.sources().length);
        g.m.onRemoved(DESK);   // SongRemoved
        assertNull(g.m.get(DESK));
        assertEquals(0, g.bus.sources().length, "sources removed");
        g.tick(NEAR, st);
        assertNotNull(g.m.get(DESK));
        g.tick(NEAR);          // DeskStates 把过期条目清掉了
        assertNull(g.m.get(DESK));
        assertEquals(0, g.bus.sources().length);
        g.tick(NEAR, st);
        g.m.tick(g.nowMs, new Object(), NEAR, List.of());   // 换世界
        assertNull(g.m.get(DESK));
        assertEquals(0, g.bus.sources().length);
        g.m.tick(g.nowMs, g.level, NEAR, List.of(st));
        g.m.clear();           // 退出
        assertNull(g.m.get(DESK));
        assertEquals(0, g.bus.sources().length);
        assertEquals(0, g.requested().size(), "everything came from the cache");
    }

    @Test void distanceHysteresis() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        g.cache.put(song, constant(sha(1), 0.5f, 96_000));
        SongState st = state(song(song, g.clk.serverMs(), List.of(meta(id, sha(1), 1f, false, false))));
        Vec3 c = DESK.getCenter();
        g.tick(c.add(0, 0, 65), st);
        assertNull(g.m.get(DESK), "not created beyond 64");
        g.tick(c.add(0, 0, 63), st);
        assertNotNull(g.m.get(DESK));
        g.tick(c.add(0, 0, 70), st);
        assertNotNull(g.m.get(DESK), "kept inside the hysteresis band");
        g.tick(c.add(0, 0, 73), st);
        assertNull(g.m.get(DESK), "destroyed beyond 72");
        assertEquals(0, g.bus.sources().length);
        g.tick(c.add(0, 0, 60), st);
        assertNotNull(g.m.get(DESK), "walking back in reuses the cache");
        assertEquals(0, g.requested().size());
        assertEquals(1, g.bus.sources().length);
    }

    /**
     * 解码好的 PCM 只给最近的 {@value SongPlaybacks#MAX_HOT} 台（"热"）：5 台都在 64 格内，只有 2 台拿着 Decoded、挂在总线上；
     * 走近别的录音台就换热；换热有 {@value SongPlaybacks#HOT_SWAP_MARGIN} 格滞回，免得在两台中间来回换。
     */
    @Test void onlyNearestDesksHoldDecodedPcm() {
        Mgr g = new Mgr();
        List<SongState> states = new ArrayList<>();
        List<BlockPos> desks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            BlockPos p = DESK.offset(i * 10, 0, 0);
            UUID song = UUID.randomUUID();
            g.cache.put(song, constant(sha(i + 1), 0.5f, 96_000));
            desks.add(p);
            states.add(new SongState(p, song(song, g.clk.serverMs(), List.of(meta(UUID.randomUUID(), sha(i + 1), 1f, false, false))),
                    null, RecPhase.IDLE, -1));
        }
        SongState[] all = states.toArray(new SongState[0]);
        java.util.function.DoubleFunction<Vec3> at = x -> DESK.getCenter().add(x, 0, 0);
        java.util.function.Supplier<Set<BlockPos>> hot = () -> {
            Set<BlockPos> out = new java.util.HashSet<>();
            for (BlockPos p : desks) {
                SongPlayback pb = g.m.get(p);
                assertNotNull(pb, "every desk in range keeps its metadata playback");
                if (pb.hasDecoded()) out.add(p);
                else assertTrue(pb.projections(g.clk.serverMs()).isEmpty(), "cold desks show no projections");
            }
            return out;
        };
        g.tick(at.apply(0), all);
        assertEquals(Set.of(desks.get(0), desks.get(1)), hot.get());
        assertEquals(2, g.bus.sources().length, "only hot desks are on the bus");
        g.tick(at.apply(12), all);   // 2 号更近了，但没超过滞回
        assertEquals(Set.of(desks.get(0), desks.get(1)), hot.get(), "no flapping inside the margin");
        g.tick(at.apply(13), all);
        assertEquals(Set.of(desks.get(1), desks.get(2)), hot.get(), "closer desk becomes hot past the margin");
        g.tick(at.apply(12), all);
        assertEquals(Set.of(desks.get(1), desks.get(2)), hot.get(), "walking back a bit does not swap again");
        g.tick(at.apply(35), all);   // 3 号、4 号都在 5 格；2 号 15 格 > 5 + 滞回，换掉
        assertEquals(Set.of(desks.get(3), desks.get(4)), hot.get());
        assertEquals(2, g.bus.sources().length);
        assertEquals(0, g.requested().size(), "everything came from the cache; cold desks never download");
    }

    @Test void newSongAtSamePosRecreatesPlayback() {
        Mgr g = new Mgr();
        SongState a = state(song(UUID.randomUUID(), -1, List.of()));
        g.tick(NEAR, a);
        SongPlayback first = g.m.get(DESK);
        SongState b = state(song(UUID.randomUUID(), -1, List.of()));
        g.tick(NEAR, b);
        assertNotSame(first, g.m.get(DESK));
        assertEquals(b.song().id(), g.m.get(DESK).songId());
    }

    // ---------------- 音箱路由

    private static dev.riffcraft.block.SpeakerPairing.Pair pairAround(BlockPos host) {
        // 朝北：右手边是 -X，所以 +X 一侧是左
        return new dev.riffcraft.block.SpeakerPairing.Pair(host.offset(2, 0, 0), host.offset(-2, 0, 0));
    }

    private static SongPlayback.DeskSpeakers speakersOf(boolean unattenuated) {
        return new SongPlayback.DeskSpeakers(pairAround(DESK), net.minecraft.core.Direction.NORTH, unattenuated);
    }

    @Test void routeSwitchRamps() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        // 站在主机左边 9 格（+X）：路由后全左
        Song s = song(r.pb.songId(), r.clk.serverMs() - 1000, List.of(meta(a, sha(1), 1f, false, false, new Vec3(9, 0, -3))));
        r.pb.update(s, 0);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        for (int i = 0; i < 3; i++) r.block();
        assertNull(r.pb.source(a).route());
        float steadyRight = r.out[2 * (BLOCK - 1) + 1];
        assertTrue(steadyRight > 0.01f, "projection feeds the right channel too");
        float prev = r.out[2 * (BLOCK - 1)];

        r.pb.setSpeakers(speakersOf(false));
        r.pb.updateSoundPositions(r.clk.serverMs());
        assertNotNull(r.pb.source(a).route());
        r.block();
        // 没有阶跃：首样本接着上一块、整块样本间隔很小
        assertEquals(prev, r.out[0], 0.01f, "first sample continues the old level");
        assertEquals(steadyRight, r.out[1], 0.01f, "right channel starts at its old level");
        for (int i = 1; i < BLOCK; i++) {
            assertTrue(Math.abs(r.out[2 * i] - r.out[2 * i - 2]) < 0.01f, "left step at " + i);
            assertTrue(Math.abs(r.out[2 * i + 1] - r.out[2 * i - 1]) < 0.01f, "right step at " + i);
            assertTrue(r.out[2 * i] + r.out[2 * i + 1] > 0.05f, "never silent at " + i);
        }
        assertTrue(r.out[2 * (BLOCK - 1) + 1] < steadyRight * 0.3f, "right channel has faded toward the left speaker");
        r.block();
        assertTrue(r.out[1] < steadyRight * 0.3f, "settled on the route");

        // 拆掉一只音箱：退回投影，同样不咔哒
        float before = r.out[2 * (BLOCK - 1)];
        r.pb.setSpeakers(new SongPlayback.DeskSpeakers(
                new dev.riffcraft.block.SpeakerPairing.Pair(DESK.offset(2, 0, 0), null), net.minecraft.core.Direction.NORTH, false));
        r.pb.updateSoundPositions(r.clk.serverMs());
        assertNull(r.pb.source(a).route());
        r.block();
        assertEquals(before, r.out[0], 0.01f);
        for (int i = 1; i < BLOCK; i++) assertTrue(Math.abs(r.out[2 * i + 1] - r.out[2 * i - 1]) < 0.01f, "step at " + i);
        r.block();
        assertEquals(steadyRight, r.out[1], 0.01f, "back on the projection");
    }

    @Test void routeFollowsTheWalkingRecorderWithoutRestartingFades() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 1000, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s, 0);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        r.pb.setSpeakers(speakersOf(false));
        r.pb.updateSoundPositions(r.clk.serverMs());
        SpeakerRoute first = r.pb.source(a).route();
        assertNotNull(first);
        assertEquals(0.7071f, first.gainL(), 1e-3f, "recorded straight in front: centered");
        assertEquals(DESK.offset(2, 0, 0).getCenter(), first.left());
        assertEquals(DESK.offset(-2, 0, 0).getCenter(), first.right());
        r.block();
        r.pb.setSpeakers(speakersOf(true));
        r.pb.updateSoundPositions(r.clk.serverMs());
        assertTrue(r.pb.source(a).route().unattenuated(), "flag change is a plain route replacement");
        for (int i = 0; i < 3; i++) r.block();
        assertTrue(r.out[0] > 0.05f);
    }

    @Test void newlyAttachedDeskTrackStartsRoutedAndWithFreshFade() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 1000, List.of(meta(a, sha(1), 1f, false, false, new Vec3(9, 0, -3))));
        r.pb.update(s, 0);
        r.pb.setSpeakers(speakersOf(false));
        // 本 tick 的 updateSoundPositions 已经过了，之后才 attach（fill→attach 的顺序）：第一块就该走路由
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        assertNotNull(r.pb.source(a).route(), "route is set by attach itself");
        r.block();
        assertTrue(r.out[1] < r.out[0] * 0.05f, "first sample already on the left speaker only: " + r.out[0] + " / " + r.out[1]);
        // 停了再放：重新挂上总线时换新的过渡状态，不从旧增益渐变
        var oldFade = r.pb.source(a).fade();
        r.pb.update(song(r.pb.songId(), -1, List.of(meta(a, sha(1), 1f, false, false, new Vec3(9, 0, -3)))), 0);   // STOP（留一次淡出）
        r.pb.update(song(r.pb.songId(), -1, List.of(meta(a, sha(1), 1f, false, false, new Vec3(9, 0, -3)))), 0);   // 拿掉
        r.pb.update(s, 0);
        assertNotSame(oldFade, r.pb.source(a).fade(), "re-added track gets a fresh route fade");
    }

    @Test void recordPlayerIgnoresSpeakers() {
        PlaybackFixtures.Rig base = new PlaybackFixtures.Rig();
        SongPlayback pb = new SongPlayback(DESK, UUID.randomUUID(), dev.riffcraft.api.SongSource.PLAYER, base.sync, base.bus);
        UUID a = UUID.randomUUID();
        pb.update(song(pb.songId(), base.clk.serverMs() - 1000, List.of(meta(a, sha(1), 1f, false, false))), 0);
        pb.attach(a, constant(sha(1), 0.5f, 96_000));
        pb.setSpeakers(speakersOf(false));
        pb.updateSoundPositions(base.clk.serverMs());
        assertNull(pb.source(a).route());
        assertNull(pb.source(a).fade(), "record player keeps the original mixing path");
    }
}
