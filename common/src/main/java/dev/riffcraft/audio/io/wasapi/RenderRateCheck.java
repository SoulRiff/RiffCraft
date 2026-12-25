package dev.riffcraft.audio.io.wasapi;

/**
 * 独占渲染"声卡取得太慢"检查（纯逻辑）。实测 Ampero II Stomp：133 帧（3.02 ms）独占能打开，但有时整条流的渲染事件平均
 * 3.68 ms 才来一次，声卡只播出约 82% 的声音。采集照常送满，积压被 {@link dev.riffcraft.audio.io.RingTrim} 一段段丢掉，
 * 听起来一直断续、音准发飘；glitch 和欠载都是 0，{@link ExclusiveWatchdog} 看不见。
 *
 * <p>监视线程每次喂一个<b>累计</b>值：成功交给声卡的帧数。开始 {@value #GRACE_NS} ns 之后按 {@value #WINDOW_NS} ns 分窗口，
 * 连续 {@value #WINDOWS} 个窗口都低于应播帧数的 {@value #MIN_RATIO} 才算：一次卡顿最多跨两个窗口，
 * 要三个就不会被单次卡顿触发。
 * 这是声卡在这个周期下的毛病，不是系统负载，而且可能中途才开始，所以整条流都查，不限开头 15 秒。只在一个线程上用。
 */
final class RenderRateCheck {
    static final long GRACE_NS = 300_000_000L, WINDOW_NS = 1_000_000_000L;
    static final int WINDOWS = 3;
    static final double MIN_RATIO = 0.93;
    /** 窗口比这还长 = 监视线程停过（系统休眠、卡顿）：这个窗口不算数，重新开始。 */
    static final long MAX_WINDOW_NS = 3 * WINDOW_NS;

    private final long startNs;
    private final double rate;
    private long t0, f0;
    private boolean based, tripped;
    private int slow;
    private double ratio = 1;

    RenderRateCheck(long startNs, double rate) {
        this.startNs = startNs;
        this.rate = rate;
    }

    /** 喂一次；这次判定为太慢返回 true（每条流只一次）。 */
    boolean sample(long nowNs, long frames) {
        if (tripped || nowNs - startNs < GRACE_NS) return false;
        if (!based) { base(nowNs, frames); return false; }
        long dt = nowNs - t0;
        if (dt < WINDOW_NS) return false;
        if (dt > MAX_WINDOW_NS) { slow = 0; base(nowNs, frames); return false; }
        ratio = (frames - f0) / (dt / 1e9 * rate);
        base(nowNs, frames);
        slow = ratio < MIN_RATIO ? slow + 1 : 0;
        tripped = slow >= WINDOWS;
        return tripped;
    }

    private void base(long t, long f) { based = true; t0 = t; f0 = f; }

    /** 最近一个完整窗口里实际播出的比例。 */
    double ratio() { return ratio; }
}
