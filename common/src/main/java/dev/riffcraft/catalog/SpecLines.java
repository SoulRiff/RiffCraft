package dev.riffcraft.catalog;

import java.util.ArrayList;
import java.util.List;

/**
 * 吉他悬停文字：不按 Shift 只显示金色一句话特点 + "按住 Shift 查看详情"；
 * 按住 Shift 显示特点 + 各项参数（按固定顺序，型号没有的项跳过）。纯逻辑，返回翻译键。
 */
public final class SpecLines {
    private SpecLines() {}

    public static final List<String> ORDER = List.of("body", "top", "neck", "fretboard", "pickups", "bridge", "controls", "hardware");

    public enum Style { GOLD, GRAY, DARK_GRAY }

    public record Line(String key, Style style) {}

    public static List<Line> lines(String modelId, List<String> fields, boolean shift) {
        List<Line> out = new ArrayList<>();
        out.add(new Line("tooltip.riffcraft." + modelId + ".tagline", Style.GOLD));
        if (!shift) {
            out.add(new Line("tooltip.riffcraft.hold_shift", Style.DARK_GRAY));
            return out;
        }
        for (String f : ORDER) {
            if (fields.contains(f)) out.add(new Line("tooltip.riffcraft." + modelId + ".spec." + f, Style.GRAY));
        }
        return out;
    }
}
