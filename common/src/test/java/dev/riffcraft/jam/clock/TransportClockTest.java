package dev.riffcraft.jam.clock;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class TransportClockTest {
    private static final long MS = 1_000_000L;
    private static final long BASE = 3_000_000_000_000L;
    private static final long OFFSET = 1234 * MS;          // 服务器时钟 = 本机 + 1234 ms
    private static final int FRAMES = 480;

    /** 零延迟喂 5 个样本，偏移精确到半毫秒以内。 */
    private static ClockSync syncedClock(long offsetNanos) {
        ClockSync s = new ClockSync();
        for (int i = 0; i < 5; i++) {
            long t = BASE + i * 200 * MS;
            s.onPong(t, Math.floorDiv(t + offsetNanos, MS), t);
        }
        assertTrue(s.synced());
        return s;
    }

    /** 可手动推进的本机纳秒时钟。 */
    private static final class FakeNanos implements java.util.function.LongSupplier {
        long now = BASE;
        @Override public long getAsLong() { return now; }
    }

    private static long serverMsAt(long clientNanos) { return Math.floorDiv(clientNanos + OFFSET, MS); }

    /** 理想位置（不取模）：服务器纳秒折成 48 kHz 采样。 */
    private static double idealSamples(long clientNanos, long startMs) {
        return (clientNanos + OFFSET - startMs * MS) * 48_000.0 / 1e9;
    }

    @Test
    void wrapsAtLoop() {
        FakeNanos clk = new FakeNanos();
        TransportClock tc = new TransportClock(syncedClock(OFFSET), clk);
        long start = serverMsAt(BASE) - 100;
        long loop = 96_000;   // 2 秒
        tc.setSong(start, loop);
        assertEquals(0, tc.positionSamples(start));
        assertEquals(480, tc.positionSamples(start + 10));
        assertEquals(0, tc.positionSamples(start + 2_000));
        assertEquals(480, tc.positionSamples(start + 2_010));
        assertEquals(95_520, tc.positionSamples(start - 10));   // 开始前也落在 [0, loop)

        // 音频块推进跨过 loop 末尾：取模后连续
        long prev = tc.nextAudioPosition(FRAMES);
        boolean wrapped = false;
        for (int i = 0; i < 400; i++) {
            clk.now += 10 * MS;
            long p = tc.nextAudioPosition(FRAMES);
            assertTrue(p >= 0 && p < loop);
            if (p < prev) wrapped = true;
            assertEquals(FRAMES, Math.floorMod(p - prev, loop), 3);
            prev = p;
        }
        assertTrue(wrapped);
    }

    /** 模拟一个本机音频时钟快/慢 ppm 的客户端；返回每秒检查点上"实际播放位置 − 理想位置"（采样）。 */
    private static double[] simulateDrift(double ppm, long seed, long start, long loop, int seconds) {
        Random r = new Random(seed);
        FakeNanos clk = new FakeNanos();
        TransportClock tc = new TransportClock(syncedClock(OFFSET), clk);
        tc.setSong(start, loop);
        double deviceRate = 48_000.0 * (1 + ppm * 1e-6);   // 设备每真实秒消耗的帧数
        long blocks = (long) (seconds * deviceRate / FRAMES);
        double[] errAtSecond = new double[seconds];
        long prev = -1;
        for (long i = 0; i < blocks; i++) {
            long deviceNanos = BASE + (long) (i * FRAMES / deviceRate * 1e9);
            clk.now = deviceNanos + (long) ((r.nextDouble() - 0.5) * 6 * MS);   // 回调时刻抖动 ±3 ms
            long p = tc.nextAudioPosition(FRAMES);
            if (prev >= 0) {
                long inc = Math.floorMod(p - prev, loop);
                assertTrue(inc >= FRAMES * 0.995 && inc <= FRAMES * 1.005, "jump of " + inc + " at block " + i);
            }
            prev = p;
            // 这一块第一帧真正被播出的时刻 = deviceNanos；误差在环上取 (−loop/2, loop/2]
            double ideal = idealSamples(deviceNanos, start) % loop;
            double err = p - ideal;
            if (err > loop / 2.0) err -= loop;
            if (err <= -loop / 2.0) err += loop;
            int sec = (int) ((deviceNanos - BASE) / 1_000_000_000L);
            if (sec < seconds) errAtSecond[sec] = err;
        }
        return errAtSecond;
    }

    @Test
    void twoDriftingClientsStayAligned() {
        long start = serverMsAt(BASE) - 5_000;
        long loop = 8 * 4 * 48_000 / 2;   // 8 小节 @ 120 BPM
        double[] fast = simulateDrift(+100, 1, start, loop, 600);
        double[] slow = simulateDrift(-100, 2, start, loop, 600);
        double worst = 0;
        for (int s = 0; s < 600; s++) worst = Math.max(worst, Math.abs(fast[s] - slow[s]));
        assertTrue(worst < 480, "clients drifted apart by " + worst / 48 + " ms");
    }

    @Test
    void noJumpUnder1s() {
        FakeNanos clk = new FakeNanos();
        TransportClock tc = new TransportClock(syncedClock(OFFSET), clk);
        long start = serverMsAt(BASE) - 3_000;
        long loop = 10L * 48_000 * 60;   // 足够长，不在测试中折返
        tc.setSong(start, loop);
        long prev = tc.nextAudioPosition(FRAMES);
        long firstErr = Long.MIN_VALUE;
        for (int i = 1; i < 3_000; i++) {
            clk.now += 10 * MS;
            if (i == 100) clk.now += 600 * MS;   // 本机时钟忽然跳 600 ms（< 1 s）：平滑追，不跳
            long p = tc.nextAudioPosition(FRAMES);
            long inc = p - prev;
            assertTrue(inc >= FRAMES * 0.995 && inc <= FRAMES * 1.005, "block " + i + " advanced " + inc);
            prev = p;
            if (i == 100) firstErr = (long) idealSamples(clk.now, start) - p;
        }
        long lastErr = (long) idealSamples(clk.now, start) - prev;
        assertTrue(firstErr > 28_000, "expected a ~600 ms gap to chase, got " + firstErr);
        // 480 帧一块时整数步长最多 482：每块追 2 个样本，2899 块约 5798
        long caught = firstErr - lastErr;
        assertTrue(caught >= 5_700 && caught <= 2_899 * 2 + 10, "catch-up rate off: caught " + caught + " samples");
    }

    @Test
    void jumpsOnRestart() {
        FakeNanos clk = new FakeNanos();
        TransportClock tc = new TransportClock(syncedClock(OFFSET), clk);
        long loop = 10L * 48_000 * 60;
        long start = serverMsAt(BASE) - 20_000;
        tc.setSong(start, loop);
        for (int i = 0; i < 50; i++) { tc.nextAudioPosition(FRAMES); clk.now += 10 * MS; }

        // 重新开始：新的开始时刻 → 立即跳到新位置
        long restart = serverMsAt(clk.now);
        tc.setSong(restart, loop);
        assertEquals(idealSamples(clk.now, restart), tc.nextAudioPosition(FRAMES), 48);

        // 同一首歌但期望位置差 > 1 秒（如暂停后恢复）→ 也直接跳
        for (int i = 0; i < 10; i++) { clk.now += 10 * MS; tc.nextAudioPosition(FRAMES); }
        clk.now += 1_500 * MS;
        assertEquals(idealSamples(clk.now, restart), tc.nextAudioPosition(FRAMES), 48);
    }

    @Test
    void resendingSameSongDoesNotJump() {
        FakeNanos clk = new FakeNanos();
        TransportClock tc = new TransportClock(syncedClock(OFFSET), clk);
        long start = serverMsAt(BASE) - 3_000;
        long loop = 10L * 48_000 * 60;
        tc.setSong(start, loop);
        long prev = tc.nextAudioPosition(FRAMES);
        for (int i = 1; i < 200; i++) {
            clk.now += 10 * MS;
            if (i == 50) clk.now += 300 * MS;              // 本机位置落后 300 ms，正在平滑追
            if (i == 60) tc.setSong(start, loop);         // 服务器重发同一首歌（值相同）：不能因此跳
            long p = tc.nextAudioPosition(FRAMES);
            long inc = p - prev;
            assertTrue(inc >= FRAMES * 0.995 && inc <= FRAMES * 1.005, "block " + i + " advanced " + inc);
            prev = p;
        }
    }

    /**
     * 输出线程一口气连混 3 块（同一时刻），每 30 ms 一次：每串第一块的位置一直等于此刻的服务器位置，
     * 不会被后两块"超前"的误差往回拉（节拍器也是这样锚定的）。
     */
    @Test
    void burstsOfBlocksDoNotBiasPosition() {
        FakeNanos clk = new FakeNanos();
        ClockSync sync = syncedClock(OFFSET);
        TransportClock tc = new TransportClock(sync, clk);
        long start = serverMsAt(BASE) - 500;
        tc.setSong(start, 96_000 * 100);
        for (int burst = 0; burst < 1000; burst++) {
            long first = tc.nextAudioSample(FRAMES);
            assertEquals((sync.serverNowNanos(clk.now) - start * MS) * 48_000.0 / 1e9, first, 1.0, "burst " + burst);
            assertEquals(first + FRAMES, tc.nextAudioSample(FRAMES));
            assertEquals(first + 2 * FRAMES, tc.nextAudioSample(FRAMES));
            clk.now += 30 * MS;
        }
    }

    /** 不取模的位置：开始时刻还没到时为负。 */
    @Test
    void rawSampleIsNegativeBeforeStart() {
        FakeNanos clk = new FakeNanos();
        ClockSync sync = syncedClock(OFFSET);
        TransportClock tc = new TransportClock(sync, clk);
        long start = serverMsAt(BASE) + 100;
        tc.setSong(start, 96_000);
        long raw = tc.nextAudioSample(FRAMES);
        assertTrue(raw < -4700);
        assertEquals((sync.serverNowNanos(clk.now) - start * MS) * 48_000.0 / 1e9, raw, 1.0);
    }

    @Test
    void noSongReturnsZero() {
        TransportClock tc = new TransportClock(syncedClock(OFFSET), new FakeNanos());
        assertEquals(0, tc.nextAudioPosition(FRAMES));
        assertEquals(0, tc.positionSamples(123_456));
        assertThrows(IllegalArgumentException.class, () -> tc.setSong(0, 0));
    }

    @Test
    void nextAudioPositionAllocatesNothing() {
        var mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        Assumptions.assumeTrue(mx.isThreadAllocatedMemoryEnabled());
        long tid = Thread.currentThread().getId();
        FakeNanos clk = new FakeNanos();
        TransportClock tc = new TransportClock(syncedClock(OFFSET), clk);
        tc.setSong(serverMsAt(BASE), 96_000);
        Runnable cycle = () -> { clk.now += 10 * MS + (clk.now % 7) * MS; tc.nextAudioPosition(FRAMES); };
        for (int i = 0; i < 20_000; i++) cycle.run();
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 50_000; i++) cycle.run();
        assertTrue(mx.getThreadAllocatedBytes(tid) - before <= 1024);
    }
}
