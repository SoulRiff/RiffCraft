package dev.riffcraft.audio.io;

/**
 * 输出队列的决策（纯逻辑、单线程、零分配）：每写一块问一次，按 {@link OutputQueuePolicy} 决定丢块 / 排队 / 排队并开始播，
 * 并数丢块和断流重启的次数（写进 latest.log 的电平行，用户的日志就能看出输出有没有在丢块/断流）。
 * OpenAL 后端和 {@code OutputQueueControlTest} 的模拟共用这一份逻辑。
 */
public final class OutputQueueControl {
    public enum Action { DROP, QUEUE, QUEUE_AND_PLAY }

    private OutputQueuePolicy policy;
    private final int windowWrites;
    private long drops, restarts, trims;
    private boolean fadeIn;
    private int windowCount, windowMin = Integer.MAX_VALUE;

    /** @param windowWrites 漂移修剪的观察窗口（写多少块看一次，约 1 秒：采样率 / 块大小） */
    public OutputQueueControl(OutputQueuePolicy policy, int windowWrites) {
        this.policy = policy;
        this.windowWrites = Math.max(1, windowWrites);
    }

    /**
     * @param playing     声源正在播
     * @param underran    声源播着播着停了（排队的块全播完了，已经 rewind 回初始状态）
     * @param queued      当前排队的块数（已播完的已取回）
     * @param freeBuffer  还有空闲 buffer
     */
    public Action onBlock(boolean playing, boolean underran, int queued, boolean freeBuffer) {
        fadeIn = false;
        if (underran) {
            restarts++;
            policy = policy.afterUnderrun();
            windowCount = 0;
            windowMin = Integer.MAX_VALUE;
        }
        if (policy.shouldDrop(queued) || !freeBuffer) {
            drops++;
            return Action.DROP;
        }
        if (playing) {
            windowMin = Math.min(windowMin, queued);
            if (++windowCount >= windowWrites) {
                boolean backlog = windowMin > policy.trimAbove();
                windowCount = 0;
                windowMin = Integer.MAX_VALUE;
                if (backlog) {   // 整个窗口里最低时都在目标之上：时钟漂移攒下的积压，丢一块
                    drops++;
                    trims++;
                    return Action.DROP;
                }
            }
        }
        if (!playing && queued == 0) fadeIn = true;   // 新一轮的第一块：从 0 淡入
        return policy.needsRestart(playing, queued + 1) ? Action.QUEUE_AND_PLAY : Action.QUEUE;
    }

    /**
     * 换策略（学到更大的设备周期时）：丢块/重启计数和修剪窗口都保留；断流时长出来的目标块数也带过去
     * （新策略的基础目标比它小时，按 afterUnderrun 长到它为止，不超过新策略的上限）。
     */
    public void retune(OutputQueuePolicy p) {
        while (p.targetBlocks() < policy.targetBlocks() && p.targetBlocks() < p.grownCeiling()) p = p.afterUnderrun();
        policy = p;
    }

    /** 上一次 onBlock 排进去的那块是新一轮的第一块，要从 0 淡入。 */
    public boolean fadeIn() { return fadeIn; }

    public OutputQueuePolicy policy() { return policy; }
    public long drops() { return drops; }
    public long restarts() { return restarts; }
    /** drops 里因为漂移积压修剪掉的块数。 */
    public long trims() { return trims; }
}
