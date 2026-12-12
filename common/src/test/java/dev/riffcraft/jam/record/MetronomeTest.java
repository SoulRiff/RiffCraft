package dev.riffcraft.jam.record;

import com.sun.management.ThreadMXBean;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.song.Song;
import net.minecraft.core.BlockPos;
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
