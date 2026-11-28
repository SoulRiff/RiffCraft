package dev.riffcraft.api;

import dev.riffcraft.audio.dsp.Effect;

/**
 * 在信号链固定位置插入的处理（例如 Loop、录音、全局均衡）。用 {@link RiffCraftApi#registerChainStage} 在模组初始化时注册。
 * 处理器在音频引擎（重新）启动时于音频线程创建；之后每个音频块调用一次 {@code process}。
 * 实时约束：不分配内存、不加锁、不做 I/O；主线程要传数据给它请用 volatile 字段或无锁环形缓冲。
 */
public interface ChainStage {
    enum Position {
        /** 输入降噪、拾音器换声之后，第一个效果器之前。 */
        PRE_PEDALS,
        /** 所有效果器之后、音箱之前。 */
        POST_PEDALS,
        /** 音箱（含箱体）之后、输出之前。 */
        POST_AMP
    }

    Position position();

    Effect createEffect(float sampleRate);
}
