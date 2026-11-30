package dev.riffcraft.audio.io;

/**
 * 输出队列策略（纯逻辑）。按设备真实的混音周期算出来，而不是写死块数：
 * <ul>
 *   <li>设备每次混音一口气取走 updateFrames 帧（Windows 上 OpenAL Soft 走 WASAPI，通常 480 或 1024 帧，
 *       不理会我们请求的小周期）；采集那边也按约 10 ms 一阵送来数据。</li>
 *   <li>{@link #targetBlocks}：开始/断流后先攒够这么多块再播（≈ updateFrames + 一块），一次混音取走后还有余量。</li>
 *   <li>{@link #maxBlocks}：目标之上再留 2 × ceil(updateFrames/块) + 1 块才丢块：两次混音之间可能进来两阵采集数据
 *       （采集和混音周期不整除，或者两边几乎同时到、先后抖动），这些都不能丢。</li>
 *   <li>{@link #trimAbove}：真正的积压（两边时钟漂移）不等撞上限：正常时每次混音都会把队列取到目标以下一个周期左右，
 *       一段时间里队列最低时都还在目标之上，就是积压，丢一块（{@link OutputQueueControl} 负责），延迟不会慢慢涨到上限。</li>
 *   <li>{@link #grownCeiling}：断流后目标可以每次加一块（输入那阵数据和混音几乎同时到、先后顺序抖动时），最多加到这里。</li>
 * </ul>
 * 旧的写死策略 (2, 4) 在 Windows 上最多只排 512 帧：每阵采集都撞上限丢块，每次混音又把队列取空停掉重启，听起来就是失真。
 */
public record OutputQueuePolicy(int targetBlocks, int maxBlocks, int grownCeiling, int periodBlocks) {
    /** 旧的写死策略（仅供对照测试）：排进 1 块就开始播、4 块就丢、不增长、不按漂移修剪。 */
    public static final OutputQueuePolicy LEGACY = new OutputQueuePolicy(1, 4, 1, 1 << 20);

    public OutputQueuePolicy {
        if (targetBlocks < 1 || maxBlocks <= targetBlocks || grownCeiling < targetBlocks || periodBlocks < 1)
            throw new IllegalArgumentException("bad queue policy " + targetBlocks + "/" + maxBlocks + "/" + grownCeiling + "/" + periodBlocks);
    }

    /** 由设备一次混音的帧数和我们的块大小算策略。 */
    public static OutputQueuePolicy forDevice(int updateFrames, int blockFrames) {
        if (blockFrames <= 0) throw new IllegalArgumentException("blockFrames " + blockFrames);
        updateFrames = clampUpdate(updateFrames);
        int per = Math.max(1, ceilDiv(Math.max(1, updateFrames), blockFrames));   // 一次混音取走的块数
        int target = ceilDiv(Math.max(1, updateFrames) + blockFrames, blockFrames);
        return new OutputQueuePolicy(target, target + 2 * per + 1, target + per, per);
    }

    /**
     * 一次混音的时长折成我们自己的采样率下的帧数 = 我们的采样率 / 刷新率。设备的混音频率可能和我们不同
     * （Mac 上 OpenAL Soft 跟着输出设备跑 44100 Hz，我们的 48 kHz 块被重采样），而 ALC_REFRESH 是时长，跟频率无关。
     * OpenAL Soft 报的 ALC_REFRESH 是 设备频率/混音帧数 向下取整，所以这里向上取整，宁大勿小。查不到时按块大小；最多 {@link #MAX_UPDATE_FRAMES}。
     */
    public static int updateFrames(int streamRate, int refresh, int blockFrames) {
        if (streamRate <= 0 || refresh <= 0) return blockFrames;
        return clampUpdate(Math.max(1, ceilDiv(streamRate, refresh)));
    }

    /** 需要预先分配的 OpenAL buffer 数：目标长到顶时的上限，再多一个余量。在打开时分配，实时路径上不分配。 */
    public int buffersNeeded() {
        return maxBlocks + (grownCeiling - targetBlocks) + 1;
    }

    /** 一个观察窗口里队列的最低值高于它 → 是积压，修剪一块（修剪后最低值仍不低于目标，不会因此断流）。 */
    public int trimAbove() {
        return periodBlocks >= (1 << 20) ? Integer.MAX_VALUE : targetBlocks;
    }

    public boolean shouldDrop(int queuedBlocks) {
        return queuedBlocks >= maxBlocks;
    }

    /** 声源没在播：攒够目标块数才开始（只排一块就播，下一次混音立刻又会取空）。 */
    public boolean needsRestart(boolean sourcePlaying, int queuedBlocks) {
        return !sourcePlaying && queuedBlocks >= targetBlocks;
    }

    /** 播放中断流过一次：目标和上限各加一块（到顶为止），下次攒得多一点。 */
    public OutputQueuePolicy afterUnderrun() {
        if (targetBlocks >= grownCeiling) return this;
        return new OutputQueuePolicy(targetBlocks + 1, maxBlocks + 1, grownCeiling, periodBlocks);
    }

    /** 设备周期的上限（≈ 85 ms）：查到的值比这还大多半是驱动报错了，按它排队延迟会大得没法弹。 */
    public static final int MAX_UPDATE_FRAMES = 4096;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("RiffCraft");
    private static final java.util.concurrent.atomic.AtomicBoolean CLAMP_WARNED = new java.util.concurrent.atomic.AtomicBoolean();

    static boolean clampWarned() { return CLAMP_WARNED.get(); }

    private static int clampUpdate(int frames) {
        if (frames <= MAX_UPDATE_FRAMES) return frames;
        if (!CLAMP_WARNED.getAndSet(true))
            LOG.warn("Output device reports an update of {} frames; clamping to {} (further clamps not logged)", frames, MAX_UPDATE_FRAMES);
        return MAX_UPDATE_FRAMES;
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
    }
}
