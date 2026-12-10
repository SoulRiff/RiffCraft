package dev.riffcraft.jam.clock;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ClockSyncTest {
    private static final long MS = 1_000_000L;
    private static final long BASE = 7_000_000_000_000L;   // 客户端 nanoTime 的任意起点

    /** 模拟一次往返：up/down 为单程延迟（纳秒），服务器按真实偏移回自己的单调毫秒（向下取整）。 */
    private static long ping(ClockSync s, long sent, long up, long down, long trueOffsetNanos) {
        long serverMs = Math.floorDiv(sent + up + trueOffsetNanos, MS);
        long recv = sent + up + down;
        s.onPong(sent, serverMs, recv);
        return recv;
    }

    private static long errorNanos(ClockSync s, long now, long trueOffsetNanos) {
        return s.serverNowNanos(now) - (now + trueOffsetNanos);
    }

    private static long runJitter(long seed, int samples, long trueOffset) {
        Random r = new Random(seed);
        ClockSync s = new ClockSync();
        long t = BASE;
        for (int i = 0; i < samples; i++) {
            long up = (20 + r.nextInt(101)) * MS + r.nextInt(1_000_000);
            long down = (20 + r.nextInt(101)) * MS + r.nextInt(1_000_000);
            ping(s, t, up, down, trueOffset);
            t += i < 8 ? 200 * MS : 5_000 * MS;
        }
        return errorNanos(s, t, trueOffset);
    }

    @Test
    void offsetWithin5msUnderJitter() {
        long err = runJitter(42, 30, 1234 * MS);
        assertTrue(Math.abs(err) < 5 * MS, "error " + err / 1e6 + " ms");
    }

    @Test
    void offsetWithin5msForMostSeeds() {
        // 同样的抖动下换 200 个种子：最小单程延迟夹逼法理论上约 96% 落在 5 ms 内
        int ok = 0;
        for (long seed = 0; seed < 200; seed++) if (Math.abs(runJitter(seed, 30, 1234 * MS)) < 5 * MS) ok++;
        assertTrue(ok >= 180, ok + "/200 within 5 ms");
    }

    /** 服务器时钟比本机快 ppm：跑 15 分钟（按实际发包节奏），返回进服 120 秒后每次检查的误差（ms）。 */
    private static double[] driftRun(long seed, double ppm) {
        Random r = new Random(seed);
        ClockSync s = new ClockSync();
        ClockPingSchedule sched = new ClockPingSchedule();
        long off = 1234 * MS;
        java.util.function.LongUnaryOperator server = c -> (long) ((c - BASE) * (1 + ppm * 1e-6)) + BASE + off;
        java.util.List<Double> errs = new java.util.ArrayList<>();
        for (long t = BASE; t < BASE + 15 * 60_000 * MS; t += 10 * MS) {
            if (!sched.due(t)) continue;
            long up = (20 + r.nextInt(101)) * MS + r.nextInt(1_000_000);
            long down = (20 + r.nextInt(101)) * MS + r.nextInt(1_000_000);
            long recv = t + up + down;
            s.onPong(t, Math.floorDiv(server.applyAsLong(t + up), MS), recv);
            long check = recv + 1_000 * MS;   // 两次 ping 之间
            if (check - BASE >= 120_000 * MS) errs.add(Math.abs(s.serverNowNanos(check) - server.applyAsLong(check)) / 1e6);
        }
        double[] e = errs.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        assertTrue(e.length > 300);
        return e;
    }

    @Test
    void tracksDriftingClocks() {
        // 两边单调时钟相对漂移 ±100 ppm，单程 20–120 ms 抖动，按真实节奏（260 ms × 8，之后每 2 秒）跑 15 分钟。
        // 界限：p50 < 2.5 ms、p95 < 6 ms、单次 < 15 ms（60 个随机种子扫描：p50 最差 2.06，max 最差 10.9；p95 约 7% 的种子超过 6）
        long seed = 11;
        for (double ppm : new double[]{+100, -100, 0}) {
            double[] e = driftRun(seed++, ppm);
            double p50 = e[e.length / 2], p95 = e[(int) (e.length * 0.95)], max = e[e.length - 1];
            String msg = ppm + " ppm: p50=" + p50 + " p95=" + p95 + " max=" + max;
            assertTrue(p50 < 2.5, msg);
            assertTrue(p95 < 6, msg);
            assertTrue(max < 15, msg);
        }
    }

    @Test
    void ignoresAsymmetricOutliers() {
        Random r = new Random(7);
        ClockSync s = new ClockSync();
        long off = -98_765 * MS;
        long t = BASE;
        for (int i = 0; i < 30; i++) {
            long up = (20 + r.nextInt(11)) * MS;
            long down = (20 + r.nextInt(11)) * MS;
            if (i % 3 == 0) up += 400 * MS;          // 上行卡顿
            else if (i % 3 == 1) down += 300 * MS;   // 下行卡顿
            ping(s, t, up, down, off);
            t += 200 * MS;
        }
        long err = errorNanos(s, t, off);
        assertTrue(Math.abs(err) < 5 * MS, "error " + err / 1e6 + " ms");
    }

    @Test
    void syncedAfterFiveSamples() {
        ClockSync s = new ClockSync();
        long t = BASE;
        for (int i = 0; i < 4; i++) {
            ping(s, t, 30 * MS, 30 * MS, 500 * MS);
            t += 200 * MS;
            assertFalse(s.synced());
        }
        ping(s, t, 30 * MS, 30 * MS, 500 * MS);
        assertTrue(s.synced());
        assertEquals(Math.floorDiv(t + 500 * MS, MS), s.serverNowMs(t), 1);
        s.reset();
        assertFalse(s.synced());
    }

    @Test
    void fallsBackToMedianWhenBoundsDisagree() {
        // 旧样本偏移 0、新样本偏移 +10 ms，两者的可能区间不相交 → 用往返最小 25% 的中位数
        ClockSync s = new ClockSync();
        long t = BASE;
        for (int i = 0; i < 4; i++) { ping(s, t, 2 * MS, 2 * MS, 0); t += 200 * MS; }
        for (int i = 0; i < 28; i++) { ping(s, t, MS, MS, 10 * MS); t += 200 * MS; }
        long err = errorNanos(s, t, 10 * MS);
        assertTrue(Math.abs(err) <= MS, "error " + err / 1e6 + " ms");
    }

    @Test
    void ignoresPongReceivedBeforeSent() {
        ClockSync s = new ClockSync();
        for (int i = 0; i < 6; i++) s.onPong(BASE + 10 * MS, 123, BASE);
        assertFalse(s.synced());
    }

    @Test
    void pingScheduleFastThenSlow() {
        ClockPingSchedule p = new ClockPingSchedule();
        long t = BASE;
        java.util.List<Long> pings = new java.util.ArrayList<>();
        // 每 10 ms 问一次，模拟 3 秒
        for (; t < BASE + 3_000 * MS; t += 10 * MS) if (p.due(t)) pings.add(t);
        assertEquals(8, pings.size(), "8 fast pings, then nothing until 5 s later");
        long lastFast = pings.get(7);
        assertEquals(BASE + 7 * 260 * MS, lastFast);
        // 服务器按 1 秒固定窗口限 4 次：任何 1 秒内最多 4 个
        for (int i = 0; i + 4 < pings.size(); i++) assertTrue(pings.get(i + 4) - pings.get(i) >= 1_000 * MS);
        for (; t < lastFast + 2_000 * MS; t += 10 * MS) assertFalse(p.due(t));
        assertTrue(p.due(t));
        assertFalse(p.due(t + 1_990 * MS));
        assertTrue(p.due(t + 2_000 * MS));
        p.reset();
        assertTrue(p.due(t + 2_010 * MS));
        assertFalse(p.due(t + 2_260 * MS));
        assertTrue(p.due(t + 2_270 * MS));
    }
}
