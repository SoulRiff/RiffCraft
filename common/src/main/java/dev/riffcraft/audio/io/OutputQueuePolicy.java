package dev.riffcraft.audio.io;

/**
 * 输出队列策略：排队块数达到上限就丢掉新块，避免延迟累积；源意外停止（断流）且有数据时需要重新播放。
 * targetBlocks 是正常情况下希望保持的排队块数（用于延迟估算）。
 */
public record OutputQueuePolicy(int targetBlocks, int maxBlocks) {
    public static final OutputQueuePolicy DEFAULT = new OutputQueuePolicy(2, 4);

    public boolean shouldDrop(int queuedBlocks) {
        return queuedBlocks >= maxBlocks;
    }

    public boolean needsRestart(boolean sourcePlaying, int queuedBlocks) {
        return !sourcePlaying && queuedBlocks > 0;
    }
}
