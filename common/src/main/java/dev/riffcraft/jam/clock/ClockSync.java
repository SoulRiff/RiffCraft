package dev.riffcraft.jam.clock;

import java.util.Arrays;

/**
 * 客户端估计"服务器单调毫秒 − 本机 nanoTime"的差（类 NTP 往返测量）。
 * <p>
 * 线程：{@link #onPong}、{@link #reset} 只在主线程调用；{@link #serverNowMs}、{@link #serverNowNanos}
 * 只读 volatile 字段，音频线程也可以调（不分配、不加锁）。
 * <p>
 * 估计方法：每个样本给出偏移的可能区间 [serverMs − recv, serverMs + 1 ms − sent]
 * （服务器盖章时刻一定在发出与收到之间；serverMs 是向下取整的毫秒）。最近 {@value #WINDOW} 个样本的区间取交集，
 * 用交集中点：它等于"最短上行与最短下行之差的一半"，单向卡顿的样本不会把它拉偏，
 * 同样的抖动下比"取中位数"准得多。交集为空（时钟漂移、跳变）时退回
 * "往返最小的 25% 样本，偏移 = serverMs − (sent+recv)/2，取中位数"。
 */
public final class ClockSync {
    static final int WINDOW = 32;
    static final int MIN_SAMPLES = 5;
    private static final long MS = 1_000_000L;

    // 环形样本窗口（主线程）
    private final long[] lo = new long[WINDOW];
    private final long[] hi = new long[WINDOW];
    private final long[] mid = new long[WINDOW];
    private final long[] rtt = new long[WINDOW];
    private final int[] order = new int[WINDOW];
    private final long[] pick = new long[WINDOW];
    private int count;
    private int next;

    /** 服务器纳秒（以服务器单调毫秒 × 10⁶ 为刻度）− 本机 nanoTime。 */
    private volatile long offsetNanos;
    private volatile boolean synced;

    /** 收到 ClockPong：sentNanos 是发 ping 时的本机 nanoTime，recvNanos 是收到时的本机 nanoTime。 */
    public void onPong(long sentNanos, long serverMs, long recvNanos) {
        long round = recvNanos - sentNanos;
        if (round < 0) return;   // 不可能的样本
        long server = serverMs * MS;
        lo[next] = server - recvNanos;
        hi[next] = server + MS - 1 - sentNanos;
        mid[next] = server + MS / 2 - (sentNanos + round / 2);   // 加半毫秒：serverMs 是向下取整的
        rtt[next] = round;
        next = (next + 1) % WINDOW;
        if (count < WINDOW) count++;

        long l = Long.MIN_VALUE, h = Long.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            l = Math.max(l, lo[i]);
            h = Math.min(h, hi[i]);
        }
        offsetNanos = l <= h ? l + (h - l) / 2 : medianOfFastest();
        if (count >= MIN_SAMPLES) synced = true;
    }

    /** 往返最小的 25% 样本的偏移中位数。 */
    private long medianOfFastest() {
        for (int i = 0; i < count; i++) order[i] = i;
        // 插入排序（最多 32 个）
        for (int i = 1; i < count; i++) {
            int x = order[i];
            int j = i - 1;
            while (j >= 0 && rtt[order[j]] > rtt[x]) { order[j + 1] = order[j]; j--; }
            order[j + 1] = x;
        }
        int k = (count + 3) / 4;
        for (int i = 0; i < k; i++) pick[i] = mid[order[i]];
        Arrays.sort(pick, 0, k);
        return (k & 1) == 1 ? pick[k / 2] : pick[k / 2 - 1] + (pick[k / 2] - pick[k / 2 - 1]) / 2;
    }

    /** 至少 5 个样本后为真。 */
    public boolean synced() { return synced; }

    /**
     * 本机此刻（nowNanos = System.nanoTime()）对应的服务器单调毫秒。
     * 调用方应先看 {@link #synced()}；估计在区间交集与中位数之间切换、或新样本收窄区间时，返回值可能一步跳几毫秒。
     */
    public long serverNowMs(long nowNanos) { return Math.floorDiv(nowNanos + offsetNanos, MS); }

    /** 同上，但精确到纳秒（走带时钟用，避免毫秒量化成 48 个采样的台阶）。 */
    long serverNowNanos(long nowNanos) { return nowNanos + offsetNanos; }

    /** 换服务器（登录/登出）时清空。 */
    public void reset() {
        count = 0;
        next = 0;
        synced = false;
        offsetNanos = 0;
    }
}
