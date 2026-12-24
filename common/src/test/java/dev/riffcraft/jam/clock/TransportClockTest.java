package dev.riffcraft.jam.clock;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;


import static org.junit.jupiter.api.Assertions.*;

class TransportClockTest {
    private static final long MS = 1_000_000L;
    private static final long BASE = 3_000_000_000_000L;
    private static final long OFFSET = 1234 * MS;          // 服务器时钟 = 本机 + 1234 ms
    private static final int FRAMES = 480;

    /** 可手动推进的本机纳秒时钟。 */
    private static final class FakeNanos implements java.util.function.LongSupplier {
        long now = BASE;
        @Override public long getAsLong() { return now; }
    }

    private static long serverMsAt(long clientNanos) { return Math.floorDiv(clientNanos + OFFSET, MS); }

    /**
     * 跟随共享时钟（RemoteMix 总线的块服务器时刻：已经平滑、按块偏移排好）：每块的位置就是那块时刻对应的位置，
     * 不再自己调速——一口气连混的 3 块、时钟按 0.4% 快走时都精确跟上。
     */
    @Test
    void followsSharedChunkClockExactly() {
        long[] chunk = {BASE + OFFSET};
        TransportClock tc = new TransportClock(() -> chunk[0]);
        long start = serverMsAt(BASE) - 500;
        tc.setSong(start, 96_000 * 100);
        double rate = 1.0;
        for (int burst = 0; burst < 1000; burst++) {
            if (burst == 500) rate = 1.004;   // 总线时间线在追漂移
            for (int k = 0; k < 3; k++) {
                long got = tc.nextAudioSample(FRAMES);
                assertEquals(Math.floorDiv((chunk[0] - start * MS) * 6, 125_000L), got, "burst " + burst + " chunk " + k);
                chunk[0] += (long) (10 * MS * rate);
            }
        }
    }

    /** 不取模的位置：开始时刻还没到时为负。 */
    @Test
    void rawSampleIsNegativeBeforeStart() {
        long[] chunk = {BASE + OFFSET};
        TransportClock tc = new TransportClock(() -> chunk[0]);
        long start = serverMsAt(BASE) + 100;
        tc.setSong(start, 96_000);
        long raw = tc.nextAudioSample(FRAMES);
        assertTrue(raw < -4700);
        assertEquals((chunk[0] - start * MS) * 48_000.0 / 1e9, raw, 1.0);
        chunk[0] += 2500 * MS;   // 开始后 2.4 秒：取模到 loop 里
        assertEquals(Math.floorMod(Math.floorDiv((chunk[0] - start * MS) * 6, 125_000L), 96_000), tc.nextAudioPosition(FRAMES));
    }

    @Test
    void noSongReturnsZero() {
        TransportClock tc = new TransportClock(() -> BASE + OFFSET);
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
        TransportClock tc = new TransportClock(clk);
        tc.setSong(serverMsAt(BASE), 96_000);
        Runnable cycle = () -> { clk.now += 10 * MS + (clk.now % 7) * MS; tc.nextAudioPosition(FRAMES); };
        for (int i = 0; i < 20_000; i++) cycle.run();
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 50_000; i++) cycle.run();
        assertTrue(mx.getThreadAllocatedBytes(tid) - before <= 1024);
    }
}
