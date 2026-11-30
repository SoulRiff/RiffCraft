package dev.riffcraft.audio.io;

/** 音频输入/输出后端。所有方法都只在音频线程里调用。 */
public interface AudioBackend extends AutoCloseable {
    /** 打开设备并开始采集/播放。inputDevice/outputDevice 为空串表示系统默认。失败抛异常。 */
    void open(String inputDevice, String outputDevice, int blockFrames) throws Exception;

    /** 阻塞直到读满一块；把所选通道写入 out（长度 blockFrames），乘以 gain。返回 false 表示应停止。 */
    boolean readBlock(int channel, float gain, float[] out) throws Exception;

    /** 写一块单声道信号（按左右增益转成立体声）；内部按 OutputQueuePolicy 丢块/重启。 */
    void writeBlock(float[] mono, float gainL, float gainR) throws Exception;

    LatencyEstimate latency();

    /** "OpenAL" / "Java Sound" */
    String name();

    /** 实际打开的输入设备名（"" = 系统默认）；null 表示后端不知道，按设定的名字显示。 */
    default String openedInput() { return null; }

    /** 回退原因等提示，无则 ""。 */
    String warning();

    /**
     * 停止演奏但保留设备（采集暂停、播放停止），供下次 {@link #resume()} 直接复用。
     * 返回 false 表示不支持，调用者应 close()。OpenAL 需要它：打开/关闭设备时 OpenAL Soft 持有全局锁，
     * Minecraft 渲染线程每 tick 都要拿这把锁查自己的设备是否断开，会被卡住（Windows 上约 1 秒）。
     */
    default boolean pause() { return false; }

    /** 在（可能是另一个）音频线程里恢复 pause() 过的后端。失败抛异常，调用者应 close() 并重新打开。 */
    default void resume() throws Exception {}

    /** 输出队列诊断（自打开以来的丢块数、断流重启数等），附在每秒/每分钟的电平日志行后面；没有则 ""。 */
    default String outputStats() { return ""; }

    /** 上一次 readBlock 返回 false 是因为采集卡住（超时、设备没报断开），而不是设备断开/被叫停。引擎据此决定是否重新打开。 */
    default boolean stalled() { return false; }

    /**
     * 采集卡住时只重开输入设备，播放设备/上下文/输出队列保持不动（OpenAL：开关设备要拿 OpenAL Soft 的全局锁，
     * 只开关采集设备比整套重开少拿一半）。返回 false 表示不支持，调用者整套 close() 再重新打开。
     */
    default boolean reopenCapture() throws Exception { return false; }

    /**
     * 下次 {@link #pause()} 时采集是否继续跑（只停播放）。引擎对"恢复后采集会卡住"的那套设备打开它：
     * 不停采集，恢复时只把攒下的旧数据丢掉，就不会再卡、也不用再重开设备。
     */
    default void keepCaptureWhilePaused(boolean keep) {}

    /** 设定了输入设备名、却没找到/打不开而改用了系统默认输入。 */
    default boolean inputFellBack() {
        String w = warning();
        return w != null && w.startsWith("gui.riffcraft.input_fallback");
    }

    @Override
    void close();
}
