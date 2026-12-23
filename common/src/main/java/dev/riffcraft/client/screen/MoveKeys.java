package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 站位键（← → ↑ ↓ ⟲ ⟳）：录音台面板和唱机面板共用的排布、步长表和键帽画法。
 * 方向按玩家的视角（站在方块正面看向它）：→ 是玩家的右手边，↑ 是远离玩家；转向以俯视顺时针为正。
 */
public final class MoveKeys {
    private MoveKeys() {}

    /** 从左到右的顺序；同时是语言文件里 {@code gui.riffcraft.desk.<名字>} 的后缀。 */
    public static final List<String> KEYS = List.of("move_left", "move_right", "move_up", "move_down", "rot_ccw", "rot_cw");
    /** 键的宽、间距（GUI 像素）。 */
    public static final int KEY_W = 10, KEY_GAP = 1;

    /** 键 → {dx, dz, dyaw}：玩家视角的半格步数（→ = 玩家的右，↑ = 远离玩家）和 15° 步数（顺时针为正）。 */
    public static final Map<String, int[]> MOVES = Map.of(
            "move_left", new int[]{-1, 0, 0}, "move_right", new int[]{1, 0, 0},
            "move_up", new int[]{0, -1, 0}, "move_down", new int[]{0, 1, 0},
            "rot_ccw", new int[]{0, 0, -1}, "rot_cw", new int[]{0, 0, 1});

    private static final Map<String, String[]> GLYPHS = Map.of(
            "move_left", new String[]{"00100", "01000", "11111", "01000", "00100"},
            "move_right", new String[]{"00100", "00010", "11111", "00010", "00100"},
            "move_up", new String[]{"00100", "01110", "10101", "00100", "00100"},
            "move_down", new String[]{"00100", "00100", "10101", "01110", "00100"},
            // 旋转键没有手画的点阵：直接印 ↺ ↻（原版字体里有）
            "rot_ccw", new String[]{}, "rot_cw", new String[]{});

    /** 六个键从 x 开始排成一行（y、高 h）。 */
    public static Map<String, Rect> row(int x, int y, int h) {
        Map<String, Rect> out = new LinkedHashMap<>();
        for (int i = 0; i < KEYS.size(); i++) out.put(KEYS.get(i), new Rect(x + i * (KEY_W + KEY_GAP), y, KEY_W, h));
        return out;
    }

    /** 画一个站位键的键帽和符号（active = false 时由 {@link PanelKey} 盖暗，这里照常画）。 */
    public static void drawKey(GuiGraphics g, Font font, String key, Rect r) {
        String[] glyph = GLYPHS.get(key);
        drawCap(g, r, 0xFF5A5C64, 0xFF7C7E86, 0xFF34363C, glyph, (r.w() - 5) / 2, 0xFFE2E2DC);
        if (glyph.length == 0) {
            String ch = key.equals("rot_cw") ? "\u21BB" : "\u21BA";
            g.drawString(font, ch, r.x() + (r.w() - font.width(ch)) / 2, r.y() + 1, 0xFFE2E2DC, false);
        }
    }

    /** 盖一个亮的键帽（和 tools/models/guipanel.py 的 key 同样的形状：1 像素暗缝内是键帽，上亮下暗，中间印符号）。 */
    static void drawCap(GuiGraphics g, Rect r, int face, int hi, int lo, String[] glyph, int gx, int ink) {
        int x0 = r.x() + 1, y0 = r.y() + 1, x1 = r.right() - 1, y1 = r.bottom() - 1;
        g.fill(r.x() + 1, r.y(), r.right() - 1, r.bottom(), 0xFF08080A);          // 键座
        g.fill(r.x(), r.y() + 1, r.right(), r.bottom() - 1, 0xFF08080A);
        g.fillGradient(x0, y0 + 1, x1, y1 - 1, 0xFF000000 | PanelView.shade(face & 0xFFFFFF, 1.1f), 0xFF000000 | PanelView.shade(face & 0xFFFFFF, 0.86f));
        g.fill(x0 + 1, y0, x1 - 1, y0 + 1, hi);
        g.fill(x0 + 1, y1 - 1, x1 - 1, y1, lo);
        for (int j = 0; j < glyph.length; j++) {
            for (int i = 0; i < glyph[j].length(); i++) {
                if (glyph[j].charAt(i) == '1') g.fill(r.x() + gx + i, r.y() + 3 + j, r.x() + gx + i + 1, r.y() + 4 + j, ink);
            }
        }
    }
}
