package dev.riffcraft.audio.dsp;

/** 单声道音频处理单元。参数都是 0-1。只在音频线程里调用。 */
public interface Effect {
    void setParams(float[] params);
    void process(float[] buf, int n);
    default void reset() {}
}
