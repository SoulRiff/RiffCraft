package dev.riffcraft.client.render;

import dev.riffcraft.client.ClientAudio;
import net.minecraft.client.gui.GuiGraphics;

/** "正在读取声卡 / 麦克风"的常驻标志：左下角的橙色小麦克风，采集设备开着就一直显示（演奏、测试输入、设置向导）。 */
public final class MicHud {
    private MicHud() {}

    /** '#' = 图标，'.' = 透明；外面再描 1 px 黑边。 */
    static final String[] ICON = {
            "...#...",
            "..###..",
            "..###..",
            "..###..",
            "#.###.#",
            "#..#..#",
            ".#...#.",
            "..###..",
            "...#...",
            "..###..",
    };
    static final int X = 5, FROM_BOTTOM = 15;
    private static final int COLOR = 0xFFFFA030, OUTLINE = 0xFF000000;

    public static void render(GuiGraphics g) {
        if (!ClientAudio.ENGINE.capturing()) return;
        int y0 = g.guiHeight() - FROM_BOTTOM;
        for (int pass = 0; pass < 2; pass++) {   // 先描边，再画图标
            for (int r = 0; r < ICON.length; r++) {
                for (int c = 0; c < ICON[r].length(); c++) {
                    if (ICON[r].charAt(c) != '#') continue;
                    int x = X + c, y = y0 + r;
                    if (pass == 0) g.fill(x - 1, y - 1, x + 2, y + 2, OUTLINE);
                    else g.fill(x, y, x + 1, y + 1, COLOR);
                }
            }
        }
    }
}
