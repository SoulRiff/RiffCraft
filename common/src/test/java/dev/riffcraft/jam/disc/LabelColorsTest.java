package dev.riffcraft.jam.disc;

import net.minecraft.world.item.DyeColor;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LabelColorsTest {
    private static int ch(int rgb, int shift) { return (rgb >> shift) & 0xFF; }

    private static int value(int rgb) { return Math.max(ch(rgb, 16), Math.max(ch(rgb, 8), ch(rgb, 0))); }

    private static float[] hsb(int rgb) { return Color.RGBtoHSB(ch(rgb, 16), ch(rgb, 8), ch(rgb, 0), null); }

    @Test
    void sixteenDyesDefaultRedUnchanged() {
        assertEquals(16, LabelColors.DYES.size());
        assertEquals(DyeColor.RED, LabelColors.DEFAULT);
        assertEquals(LabelColors.DYES.get(DyeColor.RED), LabelColors.DEFAULT_RGB);
        // 默认红 = 用户认可的唱片贴图上的标签红（206, 44, 44），不跟着提亮
        assertEquals(0xCE2C2C, LabelColors.DEFAULT_RGB);
    }

    @Test
    void othersBrighterThanVanillaSameHue() {
        for (DyeColor d : DyeColor.values()) {
            if (d == DyeColor.RED) continue;
            int vanilla = d.getTextureDiffuseColor() & 0xFFFFFF, label = LabelColors.DYES.get(d);
            for (int s : new int[]{16, 8, 0}) assertTrue(ch(label, s) >= ch(vanilla, s), d.getName());
            assertTrue(value(label) >= (int) Math.min(255, Math.round(value(vanilla) * LabelColors.BRIGHTEN)) - 1, d.getName());
            float[] a = hsb(vanilla), b = hsb(label);
            if (a[1] > 0.05f) {   // 几乎没有饱和度的（白、浅灰）色相没意义
                float dh = Math.abs(a[0] - b[0]);
                assertTrue(Math.min(dh, 1 - dh) < 0.02f, d.getName() + " hue " + a[0] + " -> " + b[0]);
            }
            assertEquals(a[1], b[1], 0.03f, d.getName() + " saturation");   // 不往白色冲淡
        }
        // 每个都提亮到大约和红色同样的倍数（206 / 176 ≈ 1.17）
        assertEquals(206.0 / 176.0, LabelColors.BRIGHTEN, 1e-9);
    }

    @Test
    void tableMatchesPythonGenerator() {
        // 与 tools/gen_accessories.py 的 LABEL_COLORS 逐个一致（预览图和游戏里是同一组颜色）
        int[] expected = {0xF9FFFE, 0xFF831E, 0xE95BDD, 0x44D1FF, 0xFFD93D, 0x96E924, 0xFF92B2, 0x7D8B90,
                0xB8B8B1, 0x1AB7B7, 0xA03AD7, 0x4650C7, 0x99623A, 0x6E911A, 0xCE2C2C, 0x545460};
        DyeColor[] order = DyeColor.values();
        for (int i = 0; i < order.length; i++) {
            assertEquals(expected[i], (int) LabelColors.DYES.get(order[i]), order[i].getName());
        }
    }

    @Test
    void darkLabelsStandOutAndStayDistinct() {
        int black = LabelColors.DYES.get(DyeColor.BLACK), gray = LabelColors.DYES.get(DyeColor.GRAY),
                light = LabelColors.DYES.get(DyeColor.LIGHT_GRAY);
        // 黑胶本体是 64 灰：黑、灰标签要明显亮于它，且黑 < 灰 < 浅灰 拉开档次
        assertTrue(value(black) >= 64 + 24, "black " + Integer.toHexString(black));
        assertTrue(value(gray) >= value(black) + 32, "gray");
        assertTrue(value(light) >= value(gray) + 32, "light gray");
        int lime = LabelColors.DYES.get(DyeColor.LIME), green = LabelColors.DYES.get(DyeColor.GREEN);
        assertTrue(value(lime) - value(green) >= 48, "lime vs green");
    }

    @Test
    void pairwiseDistinct() {
        Set<Integer> seen = new HashSet<>(LabelColors.DYES.values());
        assertEquals(16, seen.size());
        for (int a : LabelColors.DYES.values()) {
            for (int b : LabelColors.DYES.values()) {
                if (a == b) continue;
                int dist = Math.abs(ch(a, 16) - ch(b, 16)) + Math.abs(ch(a, 8) - ch(b, 8)) + Math.abs(ch(a, 0) - ch(b, 0));
                assertTrue(dist >= 40, Integer.toHexString(a) + " vs " + Integer.toHexString(b));
            }
        }
    }

    @Test
    void rgbLooksUpByDye() {
        for (DyeColor d : DyeColor.values()) assertEquals((int) LabelColors.DYES.get(d), LabelColors.rgb(d));
        assertEquals(LabelColors.DEFAULT_RGB, LabelColors.rgb(null));
    }

    @Test
    void tableMatchesPythonGeneratorFile() throws Exception {
        // tools/gen_accessories.py 写出的 label_colors.json（Python 测试保证它等于 LABEL_COLORS）和 Java 的表逐个一致
        try (var in = LabelColorsTest.class.getResourceAsStream("/label_colors.json")) {
            assertNotNull(in, "run python3 tools/gen_accessories.py");
            var o = com.google.gson.JsonParser.parseString(new String(in.readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals(16, o.size());
            for (DyeColor d : DyeColor.values()) {
                assertEquals(String.format("#%06X", LabelColors.DYES.get(d)), o.get(d.getSerializedName()).getAsString(),
                        d.getSerializedName());
            }
        }
    }
}
