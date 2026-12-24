package dev.riffcraft.jam.disc;

import net.minecraft.world.item.DyeColor;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * 母带唱片的标签颜色（§19）：16 种原版染料色，默认红色。贴图里的标签是灰度层，游戏按这里的 RGB 相乘染色。
 * 唱片物品和 .riffsong 里只存染料名（{@link DyeColor#getSerializedName()}），调色板以后再调也不影响已有的唱片和文件。
 * <ul>
 * <li>红色用用户认可的唱片贴图上的标签红 0xCE2C2C：染色是相乘，结果不会比染色值更亮，原版红 0xB02E26 的红通道（176）
 * 够不到认可贴图的 206。</li>
 * <li>其余 15 种按同样的幅度提亮（用户 2026-12-13 要求）：原版 {@link DyeColor#getTextureDiffuseColor()} 的 HSV 明度
 * 乘 {@link #BRIGHTEN}（= 206 / 176），三个通道等比放大，所以色相、饱和度不变（不往白色冲淡），最亮通道封顶 255。</li>
 * <li>灰、黑在黑胶（64 灰）上看不清，另给明度下限（{@link #MIN_VALUE}）：黑 96、灰 144，和浅灰（约 184）拉开档次。</li>
 * </ul>
 * tools/gen_accessories.py 的 LABEL_COLORS 用同一个算法算出同一张表（出预览图用），改这里要一起改。
 */
public final class LabelColors {
    public static final DyeColor DEFAULT = DyeColor.RED;
    public static final int DEFAULT_RGB = 0xCE2C2C;
    public static final double BRIGHTEN = 206.0 / 176.0;
    /** 灰、黑的明度下限（只是提亮倍数不够看清的两种）。 */
    public static final Map<DyeColor, Integer> MIN_VALUE = Map.of(DyeColor.BLACK, 96, DyeColor.GRAY, 144);
    /** 按 DyeColor 顺序（白、橙、品红……黑）。 */
    public static final Map<DyeColor, Integer> DYES;

    static {
        Map<DyeColor, Integer> m = new EnumMap<>(DyeColor.class);
        for (DyeColor d : DyeColor.values()) {
            m.put(d, d == DEFAULT ? DEFAULT_RGB : brighten(d.getTextureDiffuseColor() & 0xFFFFFF, MIN_VALUE.getOrDefault(d, 0)));
        }
        DYES = Collections.unmodifiableMap(m);
    }

    /** 明度（最亮通道）乘 BRIGHTEN、不低于 minValue、封顶 255，三个通道按同一比例放大（四舍五入）。 */
    static int brighten(int rgb, int minValue) {
        int r = (rgb >> 16) & 0xFF, g = (rgb >> 8) & 0xFF, b = rgb & 0xFF;
        int v = Math.max(r, Math.max(g, b));
        if (v == 0) return rgb;
        int target = Math.min(255, Math.max((int) Math.floor(v * BRIGHTEN + 0.5), minValue));
        double k = (double) target / v;
        return (scale(r, k) << 16) | (scale(g, k) << 8) | scale(b, k);
    }

    private static int scale(int c, double k) { return Math.min(255, (int) Math.floor(c * k + 0.5)); }

    private LabelColors() {
    }

    /** 当前调色板里这种染料的 RGB；null 用默认红。物品和文件里只存染料名，只在染色时才查这张表。 */
    public static int rgb(DyeColor dye) { return DYES.get(dye == null ? DEFAULT : dye); }
}
