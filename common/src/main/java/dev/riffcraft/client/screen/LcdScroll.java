package dev.riffcraft.client.screen;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** 液晶屏上放不下的一行字怎么滚：开头停一会儿 → 匀速滚到末尾 → 停一会儿 → 从头再来。 */
final class LcdScroll {
    private LcdScroll() {}

    static final int HOLD_MS = 1500, MS_PER_PIXEL = 35;

    /** 此刻往左移几个像素；over = 文字比屏幕宽多少（放得下时传 0 或负数，返回 0）。 */
    static int offset(int over, long nowMs) {
        if (over <= 0) return 0;
        long travel = (long) over * MS_PER_PIXEL;
        long t = Math.floorMod(nowMs, HOLD_MS * 2L + travel);
        return (int) Math.min(over, Math.max(0, t - HOLD_MS) / MS_PER_PIXEL);
    }

    /** 在 (x, y) 写一行，最宽 room 像素：放得下就静止；放不下就慢慢滚，后半句也看得到。 */
    static void draw(GuiGraphics g, Font font, String s, int x, int y, int room, int ink) {
        int over = font.width(s) - room;
        if (over <= 0) {
            g.drawString(font, s, x, y, ink, false);
            return;
        }
        g.enableScissor(x, y - 1, x + room, y + 9);
        g.drawString(font, s, x - offset(over, net.minecraft.Util.getMillis()), y, ink, false);
        g.disableScissor();
    }
}
