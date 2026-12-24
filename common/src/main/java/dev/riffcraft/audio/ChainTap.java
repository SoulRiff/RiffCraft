package dev.riffcraft.audio;

/**
 * 内部用的输出监听（不属于 {@code dev.riffcraft.api}）：拿到的是信号链自己的左右增益（音箱方位等），
 * <b>不含</b>本地"输出音量"和游戏音量。录音与实时音频上传用它：本地监听音量调到 0 不影响别人听到的声音。
 */
public interface ChainTap {
    void onChainBlock(float[] mono, int frames, float chainGainLeft, float chainGainRight, float sampleRate);
}
