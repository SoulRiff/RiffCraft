package dev.riffcraft.audio.io.wasapi;

/**
 * 周期 / 缓冲选择与延迟估算。纯计算。
 *
 * <p>延迟估算 = 输入（采集一个周期）+ 输出（渲染缓冲）+ 处理（一个周期的块）。
 * 独占事件驱动缓冲 = 1 个周期；共享缓冲 = 2 个周期。
 *
 * @param periodHnsOrZero 仅独占：对齐后的周期时长（100 ns，传给 Initialize 的 hnsBufferDuration/hnsPeriodicity）
 */
public record PeriodPlan(WasapiMode mode, int rate, int periodFrames, int bufferFrames, long periodHnsOrZero) {

    private static final double HNS_PER_SEC = 1e7;

    /**
     * 独占第一次尝试：max(最小设备周期, requestedBlock) 帧（requestedBlock 作下限；设备周期网格由后续
     * {@link #exclusiveRetry} 按 AUDCLNT_E_BUFFER_SIZE_NOT_ALIGNED 流程取整）。
     */
    public static PeriodPlan exclusive(long minPeriodHns, int rate, int requestedBlock) {
        int frames = Math.max(Math.max(1, hnsToFrames(minPeriodHns, rate)), requestedBlock);
        return new PeriodPlan(WasapiMode.EXCLUSIVE, rate, frames, frames, framesToHns(frames, rate));
    }

    /**
     * 独占重试：Initialize 返回 AUDCLNT_E_BUFFER_SIZE_NOT_ALIGNED 后，用 GetBufferSize 得到的对齐帧数，
     * hns = round(frames*1e7/rate)（四舍五入，微软文档做法），然后重新创建 IAudioClient 再 Initialize。
     */
    public static PeriodPlan exclusiveRetry(int alignedFramesFromGetBufferSize, int rate) {
        int f = alignedFramesFromGetBufferSize;
        long hns = Math.round(f * HNS_PER_SEC / rate);
        return new PeriodPlan(WasapiMode.EXCLUSIVE, rate, f, f, hns);
    }

    /**
     * 共享低延迟（IAudioClient3）：有效周期 = min + k*fundamental（≤ max）。
     * 取不小于 max(min, requestedBlock) 的最小者；超出 max 则取 max 内最大者。
     */
    public static PeriodPlan sharedLow(int fundamental, int min, int max, int requestedBlock, int rate) {
        int fund = Math.max(1, fundamental);
        int lo = Math.max(1, min);
        int want = Math.max(lo, requestedBlock);
        int k = (want - lo + fund - 1) / fund;
        int frames = lo + k * fund;
        if (frames > max) frames = lo + Math.max(0, (max - lo) / fund) * fund;
        return new PeriodPlan(WasapiMode.SHARED_LOW, rate, frames, 2 * frames, 0);
    }

    /** 普通共享：引擎默认周期。 */
    public static PeriodPlan shared(long defaultPeriodHns, int rate) {
        int frames = hnsToFrames(defaultPeriodHns, rate);
        return new PeriodPlan(WasapiMode.SHARED, rate, frames, 2 * frames, 0);
    }

    /** 按模式分派；OPENAL 无 WASAPI 周期。 */
    public static PeriodPlan plan(WasapiMode mode, int rate, long defaultPeriodHns, long minPeriodHns,
                                  int fundamental, int engineMin, int engineMax, int requestedBlock) {
        return switch (mode) {
            case EXCLUSIVE -> exclusive(minPeriodHns, rate, requestedBlock);
            case SHARED_LOW -> sharedLow(fundamental, engineMin, engineMax, requestedBlock, rate);
            case SHARED -> shared(defaultPeriodHns, rate);
            default -> throw new IllegalArgumentException("no WASAPI period for " + mode);
        };
    }

    public long periodHns() {
        return periodHnsOrZero != 0 ? periodHnsOrZero : framesToHns(periodFrames, rate);
    }

    public double inputMs() { return ms(periodFrames); }
    public double outputMs() { return ms(bufferFrames); }
    public double processingMs() { return ms(periodFrames); }
    public double latencyMs() { return inputMs() + outputMs() + processingMs(); }

    private double ms(int frames) { return frames * 1000.0 / rate; }

    static int hnsToFrames(long hns, int rate) {
        return (int) Math.ceil(hns * (double) rate / HNS_PER_SEC - 1e-9);
    }

    static long framesToHns(int frames, int rate) {
        return (long) Math.ceil(frames * HNS_PER_SEC / rate - 1e-9);
    }
}
