package dev.riffcraft.audio.io;

/** 环形缓冲积压上限：超过"两个最大 I/O 块 + 本次读取"时，丢到只剩"一个最大 I/O 块 + 本次读取"。 */
public final class RingTrim {
    private RingTrim() {}

    public static int framesToDrop(int available, int frames, int inIoFrames, int outIoFrames) {
        int io = Math.max(inIoFrames, outIoFrames);
        if (available <= 2 * io + frames) return 0;
        return available - (io + frames);
    }
}
