package dev.riffcraft.jam.client;

import dev.riffcraft.audio.io.OutputQueuePolicy;
import dev.riffcraft.audio.io.UpdateSizeLearner;

/**
 * 远程混音输出（{@link RemoteMixOutput}，拉模式：输出线程每 2 ms 看一次、把队列补满）的队列深度（纯逻辑、单线程、零分配）。
 * <p>和本地 OpenAL 输出同一套：{@link OutputQueuePolicy#forDevice} 按设备一次混音取走的帧数定目标块数
 * （≈ 一个混音周期 + 一块），而不是写死 4 块。OpenAL Soft 报的 ALC_REFRESH 不一定可信（会无视我们请求的周期），
 * 所以再用 {@link UpdateSizeLearner} 从"两次补队列之间设备实际取走了多少帧"里学：这个量同时包括设备的混音周期和
 * 输出线程自己被调度晚了多少——队列要盖住的正是它。只往大了学，零星卡顿（单个 1 秒窗口）不算。
 * <p>真断流（声源播空停了）时目标加一块（{@link OutputQueuePolicy#afterUnderrun}，到顶为止），断流后攒够目标再播。
 */
public final class RemoteQueueSizer {
    private final int blockFrames;
    private final int windowSteps;
    private UpdateSizeLearner learner;
    /** 校准：每 {@value UpdateSizeLearner#AGREE_WINDOWS} 个窗口里实际最大的一跳。 */
    private int calSteps;
    private long calMax;
    /** 因为队列不够深而断流（目标因此长了）的次数；有过一次就不再往小了校准。 */
    private int grownUnderruns;
    private OutputQueuePolicy policy;
    private int underruns, stalls, retunes;

    /**
     * @param initialUpdateFrames 由 ALC_REFRESH 折算的设备周期（我们 48 kHz 的帧）
     * @param windowSteps         学习窗口的步数（约 1 秒的补队列次数）
     */
    public RemoteQueueSizer(int initialUpdateFrames, int blockFrames, int windowSteps) {
        this.blockFrames = blockFrames;
        this.windowSteps = Math.max(1, windowSteps);
        this.policy = OutputQueuePolicy.forDevice(initialUpdateFrames, blockFrames);
        this.learner = new UpdateSizeLearner(Math.max(1, Math.min(initialUpdateFrames, OutputQueuePolicy.MAX_UPDATE_FRAMES)),
                OutputQueuePolicy.MAX_UPDATE_FRAMES, windowSteps);
    }

    /** 打开时一次分配的 OpenAL buffer 数：设备周期学到上限、又断流长到顶也够用。 */
    public static int buffersNeeded(int blockFrames) {
        return OutputQueuePolicy.forDevice(OutputQueuePolicy.MAX_UPDATE_FRAMES, blockFrames).grownCeiling() + 1;
    }

    /** 要保持排着的块数。 */
    public int target() { return policy.targetBlocks(); }

    /** 断流后攒够这么多块再开始播。 */
    public boolean readyToPlay(int queuedBlocks) { return queuedBlocks >= policy.targetBlocks(); }

    /**
     * 播放中每次补队列前调：自上次以来设备取走的帧数。返回 true = 目标刚变了（学到了更长的周期）。
     */
    public boolean onConsumed(long frames) {
        if (frames < 0) return false;
        if (grownUnderruns == 0) {
            calMax = Math.max(calMax, frames);
            if (++calSteps >= UpdateSizeLearner.AGREE_WINDOWS * windowSteps) {
                // ALC_REFRESH 报大了（Mac 上 OpenAL Soft 报 45 Hz ≈ 1067 帧，CoreAudio 实际按 512@44.1k ≈ 558 帧取）：
                // 连续几个窗口里最大的一跳都更小（登录时的卡顿只会让这一轮不缩），也从没因为队列浅断过流，就按量到的来。
                // 往小了改只在这里；平时 learner 只往大了学。
                int measured = (int) Math.max(1, Math.min(calMax, OutputQueuePolicy.MAX_UPDATE_FRAMES));
                calSteps = 0;
                calMax = 0;
                if (measured < learner.current()) {
                    learner = new UpdateSizeLearner(measured, OutputQueuePolicy.MAX_UPDATE_FRAMES, windowSteps);
                    OutputQueuePolicy p = OutputQueuePolicy.forDevice(measured, blockFrames);
                    boolean changed = p.targetBlocks() != policy.targetBlocks();
                    policy = p;
                    if (changed) retunes++;
                    return changed;
                }
            }
        }
        if (!learner.onStep(frames)) return false;
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(learner.current(), blockFrames);
        while (p.targetBlocks() < policy.targetBlocks() && p.targetBlocks() < p.grownCeiling()) p = p.afterUnderrun();   // 断流长出来的块带过去
        boolean changed = p.targetBlocks() != policy.targetBlocks();
        policy = p;
        if (changed) retunes++;
        return changed;
    }

    /** 声源播着播着播空停了（不知道原因：按队列太浅处理，目标加一块）。 */
    public void onUnderrun() { onUnderrun(0); }

    /** 输出线程自己被卡住（GC、调度）导致的断流，最多把队列加深到旧的写死深度（40 ms）：不会比改之前更深。 */
    static final int STALL_CAP_FRAMES = 4 * 480;

    /**
     * 声源播空停了。gapFrames = 这次和上次补队列之间隔了多久（帧）。
     * <ul>
     * <li>间隔超过"设备周期 + 一块"（我们有意留的余量）：是输出线程自己被卡住了（Mac 实测 24~30 ms，像是 GC / 调度），
     *     记为 stall。只加深到 {@link #STALL_CAP_FRAMES}（旧的 4 × 10 ms）为止——再深就比改之前更慢了；
     *     经常这样卡的话 learner 会从取走的帧数里学到。</li>
     * <li>间隔正常也播空了：队列对设备来说就是太浅，目标加一块（到 grownCeiling 为止）。</li>
     * </ul>
     * 两种只要加深过，以后就不再往小了校准。
     */
    public void onUnderrun(long gapFrames) {
        underruns++;
        if (gapFrames > (long) learner.current() + blockFrames) {
            stalls++;
            if ((long) policy.targetBlocks() * blockFrames >= STALL_CAP_FRAMES) return;
            grownUnderruns++;
            OutputQueuePolicy p = policy;   // 不受 grownCeiling 限制（10 ms 周期的 ceiling 只有 3 块），到 STALL_CAP 为止
            policy = new OutputQueuePolicy(p.targetBlocks() + 1, p.maxBlocks() + 1, Math.max(p.grownCeiling(), p.targetBlocks() + 1), p.periodBlocks());
            return;
        }
        grownUnderruns++;
        policy = policy.afterUnderrun();
    }

    public int updateFrames() { return learner.current(); }
    public int underruns() { return underruns; }
    public int stalls() { return stalls; }
    public int retunes() { return retunes; }

    /** 日志用（只在打开/变化时调，不在实时路径上）。 */
    public String describe() {
        return "target=" + policy.targetBlocks() + "x" + blockFrames * 1000 / 48000 + "ms update=" + learner.current()
                + " underruns=" + underruns + " stalls=" + stalls + " retunes=" + retunes;
    }
}
