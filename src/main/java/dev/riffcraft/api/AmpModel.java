package dev.riffcraft.api;

/**
 * 一种音箱（音色）。内置的是 {@code AmpVoicing} 枚举（底层都是 AmpSim）；附属模组可以实现自己的处理器。
 * 方块：{@code new dev.riffcraft.block.AmpHeadBlock(props, model)}（箱头）或 {@code new ComboAmpBlock(props, model)}（二合一），
 * 并把方块加进 RiffCraft 的箱头方块实体类型（见 {@link RiffCraftApi#addAmpBlock}）。
 * 参数固定 6 个（下标 0..5：增益、低音、中音、高音、第 5 旋钮、总音量），第 5 个旋钮的含义由音箱自己定。
 */
public interface AmpModel {
    String id();

    /** 在音频线程里创建处理器（换了音箱类型才会重建）。 */
    AmpProcessor create(float sampleRate);

    /** 面板上从左到右每个旋钮对应的参数下标（长度 6，覆盖 0..5）。 */
    int[] knobOrder();

    /** 面板上从左到右每个旋钮的名字（语言键 knob.riffcraft.<名字>，或带命名空间的完整键）。 */
    String[] knobNames();
}
