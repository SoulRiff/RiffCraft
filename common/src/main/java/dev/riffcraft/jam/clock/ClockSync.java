package dev.riffcraft.jam.clock;

import java.util.Arrays;

/**
 * 客户端估计"服务器单调毫秒 − 本机 nanoTime"的差（类 NTP 往返测量），并估计两边时钟的相对漂移（斜率）。
 * <p>
 * 线程：{@link #onPong}、{@link #reset} 只在主线程调用；{@link #serverNowMs}、{@link #serverNowNanos}
 * 只读一个 volatile 的不可变快照，音频线程也可以调（不分配、不加锁）。
 * <p>
 * 一组样本的偏移估计（{@link #estimate}）：每个样本给出偏移的可能区间 [serverMs − recv, serverMs + 1 ms − sent]
 * （服务器盖章时刻一定在发出与收到之间；serverMs 向下取整）。区间取交集，用交集中点——等于"最短上行与最短下行之差的一半"，
 * 单向卡顿的样本拉不偏它。交集为空时退回"往返最小的 25% 样本，偏移 = serverMs − (sent+recv)/2，取中位数"。
 * <p>
 * 漂移：最近 {@value #WINDOW} 个样本（每 2 秒一个，约 6 分钟）分成前后两半，各自按上面的方法估计偏移，
 * 两个估计之差除以两半中心的时间差就是斜率；先按斜率把样本校正再估计，迭代几次。两半中心相距不到 60 秒时
 * 斜率噪声太大，不用（按 0 处理）。最后用最新 {@value #OFFSET_SAMPLES} 个校正后的样本估计"现在"的偏移。
 */
public final class ClockSync {
    static final int WINDOW = 192;
    static final int OFFSET_SAMPLES = 96;
    static final int MIN_SAMPLES = 5;
    static final int MIN_HALF = 12;
    static final long MIN_SKEW_SPAN_NANOS = 60_000_000_000L;
    static final double MAX_SKEW = 500e-6;
    private static final long MS = 1_000_000L;

    /** 偏移在 tRef 时刻为 offsetAtRef，之后按 skew 线性变化。不可变，整体发布。 */
    private record Estimate(long offsetAtRef, double skew, long tRef) {}

    // 环形样本窗口（主线程）
    private final long[] sent = new long[WINDOW];
    private final long[] recv = new long[WINDOW];
    private final long[] server = new long[WINDOW];   // serverMs × 10⁶
    private final int[] order = new int[WINDOW];
    private final double[] pick = new double[WINDOW];
    private int count;
    private int next;
    private long base;   // 计算用的基准偏移（最新样本的下界），让 double 只装小数

    private volatile Estimate est = new Estimate(0, 0, 0);
    private volatile boolean synced;

    /** 收到 ClockPong：sentNanos 是发 ping 时的本机 nanoTime，recvNanos 是收到时的本机 nanoTime。 */
    public void onPong(long sentNanos, long serverMs, long recvNanos) {
        if (recvNanos < sentNanos) return;   // 不可能的样本
        sent[next] = sentNanos;
        recv[next] = recvNanos;
        server[next] = serverMs * MS;
        next = (next + 1) % WINDOW;
        if (count < WINDOW) count++;

        long tRef = recvNanos;
        base = serverMs * MS - recvNanos;
        double skew = 0;
        int h = count / 2;
        if (h >= MIN_HALF) {
            long ta = center(0, h), tb = center(h, count);
            double span = tb - ta;
            if (span >= MIN_SKEW_SPAN_NANOS) {
                for (int it = 0; it < 3; it++) skew = (estimate(h, count, skew, tb) - estimate(0, h, skew, ta)) / span;
                skew = Math.max(-MAX_SKEW, Math.min(MAX_SKEW, skew));
            }
        }
        double rel = estimate(Math.max(0, count - OFFSET_SAMPLES), count, skew, tRef);
        est = new Estimate(base + Math.round(rel), skew, tRef);
        if (count >= MIN_SAMPLES) synced = true;
    }

    /** 按时间先后第 i 个样本在环里的下标。 */
    private int at(int i) { return (next - count + i + WINDOW) % WINDOW; }

    /** 第 from..to 个样本收到时刻的中点。 */
    private long center(int from, int to) {
        long a = recv[at(from)], b = recv[at(to - 1)];
        return a + (b - a) / 2;
    }

    /** 第 [from, to) 个样本按斜率 skew 校正到 tRef 时刻后的偏移估计（相对 base，纳秒）。 */
    private double estimate(int from, int to, double skew, long tRef) {
        double lo = Double.NEGATIVE_INFINITY, hi = Double.POSITIVE_INFINITY;
        for (int i = from; i < to; i++) {
            int k = at(i);
            lo = Math.max(lo, (server[k] - recv[k] - base) - skew * (recv[k] - tRef));
            hi = Math.min(hi, (server[k] + MS - 1 - sent[k] - base) - skew * (sent[k] - tRef));
        }
        if (lo <= hi) return (lo + hi) / 2;
        return medianOfFastest(from, to, skew, tRef);
    }

    /** 往返最小的 25% 样本的偏移中位数（同样按斜率校正）。 */
    private double medianOfFastest(int from, int to, double skew, long tRef) {
        int n = to - from;
        for (int i = 0; i < n; i++) order[i] = at(from + i);
        // 插入排序（主线程，最多 192 个，每 2 秒一次）
        for (int i = 1; i < n; i++) {
            int x = order[i];
            long rx = recv[x] - sent[x];
            int j = i - 1;
            while (j >= 0 && recv[order[j]] - sent[order[j]] > rx) { order[j + 1] = order[j]; j--; }
            order[j + 1] = x;
        }
        int k = (n + 3) / 4;
        for (int i = 0; i < k; i++) {
            int x = order[i];
            long mid = sent[x] + (recv[x] - sent[x]) / 2;
            pick[i] = (server[x] + MS / 2 - mid - base) - skew * (mid - tRef);   // 加半毫秒：serverMs 向下取整
        }
        Arrays.sort(pick, 0, k);
        return (k & 1) == 1 ? pick[k / 2] : (pick[k / 2 - 1] + pick[k / 2]) / 2;
    }

    /** 至少 5 个样本后为真。 */
    public boolean synced() { return synced; }

    /**
     * 本机此刻（nowNanos = System.nanoTime()）对应的服务器单调毫秒。
     * 调用方应先看 {@link #synced()}；估计在区间交集与中位数之间切换、或新样本收窄区间时，返回值可能一步跳几毫秒。
     */
    public long serverNowMs(long nowNanos) { return Math.floorDiv(serverNowNanos(nowNanos), MS); }

    /** 同上，但精确到纳秒（走带时钟用，避免毫秒量化成 48 个采样的台阶）。不分配、不加锁。 */
    public long serverNowNanos(long nowNanos) {
        Estimate e = est;
        return nowNanos + e.offsetAtRef + (long) (e.skew * (nowNanos - e.tRef));
    }

    /** 换服务器（登录/登出）时清空。 */
    public void reset() {
        count = 0;
        next = 0;
        synced = false;
        est = new Estimate(0, 0, 0);
    }
}
