package dev.riffcraft.jam.clock;

/**
 * 什么时候发 ClockPing：进服后每 260 ms 一次共 8 次，之后每 2 秒一次（包很小，样本多了漂移估计更准）。纯逻辑，主线程每 tick 问一次。
 * 260 ms 而不是 200 ms：服务器按 1 秒固定窗口每人限 4 次，间隔 260 ms 时任何 1 秒里最多 4 个（加上抖动也放得下）。
 */
public final class ClockPingSchedule {
    static final long FAST_INTERVAL_NANOS = 260_000_000L;
    static final int FAST_COUNT = 8;
    static final long SLOW_INTERVAL_NANOS = 2_000_000_000L;

    private int sent;
    private long last;

    /** 现在该发吗？返回 true 即视为已发出。 */
    public boolean due(long nowNanos) {
        if (sent > 0 && nowNanos - last < (sent < FAST_COUNT ? FAST_INTERVAL_NANOS : SLOW_INTERVAL_NANOS)) return false;
        last = nowNanos;
        sent++;
        return true;
    }

    /** 重新进服：从快速阶段重新开始。 */
    public void reset() { sent = 0; }
}
