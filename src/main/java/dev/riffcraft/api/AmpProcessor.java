package dev.riffcraft.api;

import dev.riffcraft.audio.dsp.Effect;

/** 音箱的处理器：6 个参数（{@link #setParams}）+ 箱体数量（0 = 没接箱体，二合一至少 1）。只在音频线程里调用。 */
public interface AmpProcessor extends Effect {
    void setCabinets(int cabinets);
}
