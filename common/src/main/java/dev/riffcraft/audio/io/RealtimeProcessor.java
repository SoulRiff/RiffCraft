package dev.riffcraft.audio.io;

/** 在实时音频线程里调用：原地处理一块单声道信号，并给出左右输出增益。不得阻塞、尽量不分配内存。 */
public interface RealtimeProcessor {
    /** @param outGains 长度 2，写入 [左, 右] 增益 */
    void process(float[] monoInOut, int frames, float[] outGains);
}
