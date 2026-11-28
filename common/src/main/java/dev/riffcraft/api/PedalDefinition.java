package dev.riffcraft.api;

import dev.riffcraft.audio.dsp.Effect;

/**
 * 一种效果器的定义。内置效果器是 {@code PedalType} 枚举；附属模组实现这个接口，再注册物品
 * {@code new dev.riffcraft.item.PedalItem(definition, properties)} 即可（放进效果器板、地上、手持、踩钉都自动支持）。
 * 面板界面读 {@code assets/<物品命名空间>/panels/<物品路径>.txt}（格式见 docs/EXTENDING.md §7），没有就用原版滑条。
 */
public interface PedalDefinition {
    /** 物品 id（内置为路径，如 "pedal_verdant_od"；附属模组建议 "命名空间:路径"，仅用于日志与识别）。 */
    String itemId();

    /** 旋钮数（0–3；面板与模型按最多 3 个设计）。 */
    int knobCount();

    /** 第 i 个旋钮名的语言键。 */
    String knobKey(int i);

    /** 第 i 个旋钮的缺省值（0..1）。 */
    float defaultValue(int i);

    /** 在音频线程里创建效果实例（每个槽位一个；类型不变时会一直复用）。 */
    Effect createEffect(float sampleRate);

    /** 是否"时间类"效果（延迟、混响、Loop…）：K 菜单会提示"回声来自效果器"。 */
    default boolean timeBased() { return false; }
}
