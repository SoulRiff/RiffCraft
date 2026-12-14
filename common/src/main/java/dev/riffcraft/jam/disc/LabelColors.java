package dev.riffcraft.jam.disc;

import net.minecraft.world.item.DyeColor;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * 母带唱片的标签颜色（§19）：16 种原版染料色，默认红色。贴图里的标签是灰度层，游戏按这里的 RGB 相乘染色。
 * <p>除红色外都是原版 {@link DyeColor#getTextureDiffuseColor()}。红色用用户认可的唱片贴图上的标签红 0xCE2C2C：
 * 染色是相乘，结果不会比染色值更亮，原版红 0xB02E26 的红通道（176）够不到认可贴图的 206，默认红就会和认可的样子对不上。
 * <p>tools/gen_accessories.py 的 LABEL_COLORS 是同一张表（出预览图用），改这里要一起改。
 */
public final class LabelColors {
    public static final DyeColor DEFAULT = DyeColor.RED;
    public static final int DEFAULT_RGB = 0xCE2C2C;
    /** 按 DyeColor 顺序（白、橙、品红……黑）。 */
    public static final Map<DyeColor, Integer> DYES;

    static {
        Map<DyeColor, Integer> m = new EnumMap<>(DyeColor.class);
        for (DyeColor d : DyeColor.values()) m.put(d, d == DEFAULT ? DEFAULT_RGB : d.getTextureDiffuseColor() & 0xFFFFFF);
        DYES = Collections.unmodifiableMap(m);
    }

    private LabelColors() {
    }

    public static boolean isValid(int rgb) { return DYES.containsValue(rgb); }

    /** 不是 16 种之一（旧物品、被改过的 NBT）就退回默认红。 */
    public static int orDefault(int rgb) { return isValid(rgb) ? rgb : DEFAULT_RGB; }
}
