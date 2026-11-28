package dev.riffcraft.audio.io;

/**
 * 输出取数闸门（只在输出回调线程使用）：开始时、以及断流之后，先攒够"一个输入块 + 一个输出块"的安全余量再读，
 * 避免输入、输出块大小或采样率不同时反复断流（爆音）。正常播放中够一块就读。
 */
public final class JitterGate {
    private boolean primed;

    public boolean canRead(int available, int frames, int inIoFrames) {
        if (!primed) {
            primed = available >= inIoFrames + frames;
            return primed;
        }
        if (available < frames) {
            primed = false;   // 断流：重新攒余量
            return false;
        }
        return true;
    }
}
