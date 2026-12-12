package dev.riffcraft.jam.record;

import com.sun.management.ThreadMXBean;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.song.Song;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class MetronomeTest {
    // 120 BPM：一拍 24000 样本
    static final Song SONG = Song.create(new UUID(1, 1), new UUID(0, 1));

    /** 按频率估计：过零次数 / 2 / 时长。 */
    private static double freqOf(float[] buf, int from, int n) {
        int zc = 0;
        for (int i = from + 1; i < from + n; i++) if ((buf[i - 1] < 0) != (buf[i] < 0)) zc++;
        return zc / 2.0 / (n / 48000.0);
    }

    private static float peak(float[] b, int from, int n) {
        float p = 0;
        for (int i = from; i < from + n; i++) p = Math.max(p, Math.abs(b[i]));
        return p;
    }

    /** 渲染 [from, from+n) 的节拍器输出（相对录音起点的样本位置）。 */
    private static float[] render(Metronome.Schedule s, long from, int n) {
        float[] out = new float[n];
        Metronome.render(s, from, out, n);
        return out;
    }

    @Test void metronomeAccentOnBeat1() {
        Metronome.Schedule s = Metronome.Schedule.of(SONG, 0);
        assertEquals(24000.0, s.beatSamples(), 1e-9);
        float[] bar = render(s, 0, 4 * 24000);
        int win = 600;   // 咔嗒前 12.5 ms
        double f1 = freqOf(bar, 0, win);
        assertEquals(1500, f1, 120, "beat 1 is the 1.5 kHz accent");
        for (int b = 1; b < 4; b++) {
            double f = freqOf(bar, b * 24000, win);
            assertEquals(1000, f, 120, "beat " + (b + 1) + " is 1 kHz");
        }
        // 预备拍那一小节的第 1 拍也是重拍
        float[] countIn = render(s, -4 * 24000, 24000);
        assertEquals(1500, freqOf(countIn, 0, win), 120);
    }

    @Test void clicksAreShortAtMinus12dBFS() {
        assertEquals(720, Metronome.CLICK_SAMPLES, "15 ms");
        float[] b = render(Metronome.Schedule.of(SONG, 0), 0, 24000);
        float p = peak(b, 0, Metronome.CLICK_SAMPLES);
        double db = 20 * Math.log10(p);
        assertEquals(-12, db, 0.6, "peak " + db + " dBFS");
        // 快速衰减：最后 1/3 的峰值远小于开头
        assertTrue(peak(b, 480, 240) < p * 0.1f);
        // 咔嗒之外全是 0
        assertEquals(0f, peak(b, Metronome.CLICK_SAMPLES, 24000 - Metronome.CLICK_SAMPLES));
    }

    @Test void countInAlwaysHeardLoopOnlyWithFlag() {
        Song off = SONG.withMetronome(false);
        Metronome.Schedule s = Metronome.Schedule.of(off, 0);
        float[] countIn = render(s, -4 * 24000, 4 * 24000);
        for (int b = 0; b < 4; b++) assertTrue(peak(countIn, b * 24000, 200) > 0.1f, "count-in beat " + b);
        float[] loop = render(s, 0, (int) off.loopSamples());
        assertEquals(0f, peak(loop, 0, loop.length), "metronome off: silent while recording");

        Metronome.Schedule on = Metronome.Schedule.of(SONG, 0);
        float[] loopOn = render(on, 0, (int) SONG.loopSamples());
        for (int b = 0; b < 16; b++) assertTrue(peak(loopOn, b * 24000, 200) > 0.1f, "loop beat " + b);
        // 一轮结束后不再响（下一轮第 1 拍不响）
        assertEquals(0f, peak(render(on, SONG.loopSamples(), 24000), 0, 24000));
    }

    @Test void clickSplitAcrossBlocksIsSeamless() {
        Metronome.Schedule s = Metronome.Schedule.of(SONG, 0);
        float[] whole = render(s, -100, 1000);
        float[] a = render(s, -100, 333), b = render(s, 233, 667);
        for (int i = 0; i < 333; i++) assertEquals(whole[i], a[i]);
        for (int i = 0; i < 667; i++) assertEquals(whole[333 + i], b[i]);
    }

    @Test void readFollowsServerClockAndIsLocal() {
        AtomicLong serverNanos = new AtomicLong(-4 * 500_000_000L);   // 预备拍开头（录音起点 = 0 ms）
        Metronome m = new Metronome(serverNanos::get);
        assertTrue(m.local());
        float[] block = new float[480];
        assertFalse(m.read(block, 480), "not started");
        m.start(Metronome.Schedule.of(SONG, 0));
        assertTrue(m.read(block, 480));
        assertEquals(1500, freqOf(block, 0, 480), 150, "first count-in click is the accent");
        assertFalse(m.finished(0));
        assertTrue(m.finished(Math.round(SONG.loopMs()) + 100));
        m.stop();
        assertFalse(m.read(block, 480));
    }

    /**
     * 节拍器走播放混音（RemoteMix），不进 AudioTap：混音总线上咔嗒响着的时候，tap 只收到信号链输出（这里是一段非零的吉他信号），
     * 录下来的每个样本都和吉他信号逐位相同，没有一点咔嗒能量。
     */
    @Test void metronomeNotInTap() {
        AtomicLong nanos = new AtomicLong(1_000_000_000L);
        RecorderAlignmentTest.Harness h = new RecorderAlignmentTest.Harness(nanos, 0, -1);
        Metronome m = new Metronome(() -> nanos.get() + h.serverOffsetNanos);
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        bus.add(m);
        bus.setListener(new RemoteMix.Listener(0, 0, 0, 0f, 0f, 1f));   // 其他玩家音量 0 也照样听得到节拍器
        long startMs = h.serverMs(nanos.get()) + 2000;   // 120 BPM：预备拍 2 秒
        h.recorder.arm(BlockPos.ZERO, startMs, 48000);
        m.start(Metronome.Schedule.of(SONG, startMs));

        float[] guitar = new float[480];
        float[] out = new float[960];
        float busPeak = 0;
        long idx = 0;
        while (!h.recorder.encoded()) {
            bus.mix(out, 480);
            for (float v : out) busPeak = Math.max(busPeak, Math.abs(v));
            for (int i = 0; i < 480; i++) guitar[i] = guitarAt(idx + i);
            h.recorder.tap().onBlock(guitar, 480, 1f, 1f, 48000f);
            idx += 480;
            nanos.addAndGet(10_000_000L);
            h.recorder.tick(nanos.get() / 1_000_000L, h.serverNanos(nanos.get()));
            assertTrue(nanos.get() < 10_000_000_000L, "never finished");
        }
        assertTrue(busPeak > 0.2f, "metronome audible on the bus: " + busPeak);
        float[] take = h.take();
        assertEquals(48000, take.length);
        // 找到这段录音在吉他信号里的起点，然后逐样本比较
        int off = -1;
        for (int s0 = 0; s0 < idx && off < 0; s0++) {
            boolean ok = true;
            for (int i = 0; i < 16 && ok; i++) ok = take[i] == guitarAt(s0 + i);
            if (ok) off = s0;
        }
        assertTrue(off >= 0, "take is a slice of the guitar signal");
        for (int i = 0; i < take.length; i++) assertEquals(guitarAt(off + i), take[i], "sample " + i + " differs from the guitar");
    }

    private static float guitarAt(long i) { return (float) (0.5 * Math.sin(i * 0.013) * Math.cos(i * 0.0007)); }

    /**
     * 假输出设备（与 RemoteMixOutput 的 OpenAL 路径同一模型）：每块 10 ms，设备自身延迟 D，排满 target 块才开始播；
     * 每块混音前把"这一块真实的提前量"（前面排着的块 + 设备延迟 − 当前块已播部分）写到总线上。
     * 块 i 实际出声时刻 = 开播时刻 + i × 10 ms + D。
     */
    static final class FakeOutput {
        static final long BLOCK_US = 10_000;
        final RemoteMix.Bus bus;
        final long deviceUs;
        final int target;
        final float[] out = new float[2 * 480];
        long playStart = -1;
        int mixed;
        /** 每块：混音时刻、出声时刻（开播后才知道）。 */
        final java.util.List<long[]> blocks = new java.util.ArrayList<>();

        FakeOutput(RemoteMix.Bus bus, long deviceUs, int target) { this.bus = bus; this.deviceUs = deviceUs; this.target = target; }

        void pump(long nowUs) {
            int played = 0;
            long partial = 0;
            if (playStart >= 0) {
                long el = nowUs - playStart;
                played = (int) Math.min(mixed, el / BLOCK_US);
                partial = played < mixed ? el % BLOCK_US : 0;
            }
            int queued = mixed - played;
            while (queued < target) {
                long ahead = deviceUs - partial;
                bus.setBlockLeadMicros(ahead + queued * BLOCK_US);
                bus.mix(out, 480);
                blocks.add(new long[]{nowUs, playStart >= 0 ? playStart + mixed * BLOCK_US + deviceUs : -1});
                mixed++;
                queued++;
            }
            if (playStart < 0) {   // 冷启动：一口气排满后才开播
                playStart = nowUs;
                for (int i = 0; i < blocks.size(); i++) blocks.get(i)[1] = playStart + i * BLOCK_US + deviceUs;
            }
        }
    }

    /** 冷启动（一口气排满）和热设备两种情况下，录音用的"咔嗒到耳朵"延迟都等于节拍器对齐那一块真正的出声延迟。 */
    @Test void clickToEarIsTheAnchoredBlocksRealLead() {
        for (boolean warm : new boolean[]{false, true}) {
            long[] nowUs = {1_000_000};
            RemoteMix.Bus bus = new RemoteMix.Bus(480);
            Metronome m = new Metronome(() -> nowUs[0] * 1000L, bus::blockLeadMicros);
            bus.add(m);
            bus.setListener(new RemoteMix.Listener(0, 0, 0, 0f, 0f, 1f));
            FakeOutput dev = new FakeOutput(bus, 20_000, 4);
            assertEquals(-1, m.clickToEarMs(), "unknown before anchoring");
            if (warm) {
                for (int i = 0; i < 50; i++) { dev.pump(nowUs[0]); nowUs[0] += 2_345; }   // 跑一阵、相位随意
            }
            int anchorBlock = dev.mixed;
            m.start(Metronome.Schedule.of(SONG, nowUs[0] / 1000 + 2000));
            for (int i = 0; i < 20; i++) { dev.pump(nowUs[0]); nowUs[0] += 2_345; }
            long[] b = dev.blocks.get(anchorBlock);
            double realMs = (b[1] - b[0]) / 1000.0;
            assertEquals(realMs, m.clickToEarMs(), 1e-9, (warm ? "warm" : "cold") + " device");
            if (!warm) {
                assertEquals(20.0, realMs, 1e-9, "cold: first block of the burst is heard after the device latency only");
                double steadyStateMs = (dev.target - 1) * 10 + 20;
                assertNotEquals(steadyStateMs, m.clickToEarMs(), "the old steady-state estimate overcompensates");
            }
        }
    }

    /**
     * WASAPI 一次要很多帧（这里 1440 = 3 块）：Bus.mix 按 480 帧切块，每块的提前量 = 本次调用的基准 + 块偏移。
     * 节拍器在第 2 块（第 480 帧起）才开始（排在它前面的声源在自己的 read 里调 start），对齐的就是第 2 块，
     * clickToEarMs 必须等于第 2 块真正出声的延迟（基准 + 10 ms），而不是第 1 块的。
     */
    @Test void anchorOnLaterChunkOfALargeWriteUsesThatChunksLead() {
        long[] nowUs = {1_000_000};
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        Metronome m = new Metronome(() -> nowUs[0] * 1000L, bus::blockLeadMicros);
        int[] chunk = {0};
        bus.add(new RemoteMix.MixSource() {   // 排在节拍器前面：第 2 块时启动节拍器
            @Override public boolean read(float[] block, int frames) {
                if (chunk[0]++ == 1) m.start(Metronome.Schedule.of(SONG, nowUs[0] / 1000 + 2000));
                return false;
            }
            @Override public Vec3 position() { return null; }
        });
        bus.add(m);
        bus.setListener(new RemoteMix.Listener(0, 0, 0, 0f, 0f, 1f));
        long padUs = 25_000, deviceUs = 12_000;   // 写之前已排 25 ms、设备 12 ms：这次写的第 0 帧在 37 ms 后出声
        bus.setBlockLeadMicros(deviceUs + padUs);
        float[] out = new float[2 * 1440];
        bus.mix(out, 1440);
        double heardChunk1Ms = (deviceUs + padUs + 480 * 1_000_000L / 48000) / 1000.0;
        assertEquals(heardChunk1Ms, m.clickToEarMs(), 1e-9);
        assertEquals(deviceUs + padUs, bus.blockLeadMicros(), "base restored after the call");
    }

    @Test void readAllocatesZero() {
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        long tid = Thread.currentThread().getId();
        long[] now = {0};
        Metronome m = new Metronome(() -> now[0]);
        m.start(Metronome.Schedule.of(SONG.withBars(32), 0));
        float[] block = new float[480];
        for (int i = 0; i < 20_000; i++) { m.read(block, 480); now[0] += 10_000_000L; }
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 20_000; i++) { m.read(block, 480); now[0] += 10_000_000L; }
        assertTrue(mx.getThreadAllocatedBytes(tid) - before <= 1024);
    }
}
