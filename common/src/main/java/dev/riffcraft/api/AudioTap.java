package dev.riffcraft.api;

/**
 * 输出监听：每个音频块处理完、送去播放之前调用（单声道 + 左右增益）。
 * 用于游戏内录音、把声音发给其他玩家（乐队）、可视化等。
 * 在音频线程里调用：只做拷贝（如写进自己的环形缓冲），不要阻塞、不要分配；抛出的异常会被吞掉，不影响播放。
 */
@FunctionalInterface
public interface AudioTap {
    void onBlock(float[] mono, int frames, float gainLeft, float gainRight, float sampleRate);
}
