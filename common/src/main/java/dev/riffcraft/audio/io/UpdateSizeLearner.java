package dev.riffcraft.audio.io;

/**
 * 从输出线路帧位置的跳变里学设备一次混音取走多少帧（纯逻辑、零分配，Java Sound 用）。
 * 每个窗口（约 1 秒的写次数）取最大的一次跳变（夹到 max）；连续 {@value #AGREE_WINDOWS} 个窗口的最大值都比现在的大、
 * 且彼此相差不到 ±25%，才换成这几个窗口里最大的那个（只往大了换）。某个窗口的最大值不超过现在的 → 连续计数清零。
 * 这样整个会话里零星的 GC 卡顿（各自只占一个窗口）不会把延迟一点点顶上去；设备真的换成更长的周期时几秒内就学到。
 */
public final class UpdateSizeLearner {
    public static final int AGREE_WINDOWS = 3;

    private final int max, windowSteps;
    private int current;
    private int count;
    private long windowMax;
    private int streak, streakRef, streakMax;

    /**
     * @param initial     起始估计（帧）
     * @param max         上限（帧）
     * @param windowSteps 一个窗口的步数（约 1 秒：采样率 / 块大小）
     */
    public UpdateSizeLearner(int initial, int max, int windowSteps) {
        this.current = Math.min(initial, max);
        this.max = max;
        this.windowSteps = Math.max(1, windowSteps);
    }

    /** 记一次（播放中）两次写之间帧位置的跳变。返回 true 表示 {@link #current()} 刚变大。 */
    public boolean onStep(long step) {
        if (step > windowMax) windowMax = step;
        if (++count < windowSteps) return false;
        int w = (int) Math.min(windowMax, max);
        count = 0;
        windowMax = 0;
        if (w <= current) { streak = 0; return false; }
        if (streak > 0 && Math.abs(w - streakRef) * 4L <= streakRef) {
            streak++;
            streakMax = Math.max(streakMax, w);
        } else {
            streak = 1;
            streakRef = w;
            streakMax = w;
        }
        if (streak < AGREE_WINDOWS) return false;
        streak = 0;
        current = streakMax;
        return true;
    }

    public int current() { return current; }
}
