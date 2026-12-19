package dev.riffcraft.client.screen;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** 输入电平表（K 菜单和设置向导共用）：−60…0 dB，刻度、峰值保持（1.5 秒）、降噪门限（蓝线）。高 11 像素。 */
final class LevelMeter {
    static final int HEIGHT = 11;
    private float peakHoldDb = -60f;
    private long peakHoldAt;

    /** peak 是线性峰值（0…1）；gateDb 是降噪门限。 */
    void draw(GuiGraphics g, int left, int y, int w, float peak, double gateDb, long nowMs) {
        double db = 20 * Math.log10(Math.max(peak, 1e-5));
        if (db >= peakHoldDb || nowMs - peakHoldAt > 1500) { peakHoldDb = (float) Math.max(-60, db); peakHoldAt = nowMs; }
        g.fill(left, y, left + w, y + 11, 0xFF202020);
        int color = db > -3 ? 0xFFE04040 : db > -12 ? 0xFFE0C040 : 0xFF40C060;
        g.fill(left + 1, y + 1, left + 1 + (int) ((w - 2) * frac(db)), y + 10, color);
        for (int t : new int[]{-48, -36, -24, -12, -6, -3}) {
            int tx = left + 1 + (int) ((w - 2) * frac(t));
            g.fill(tx, y + 8, tx + 1, y + 11, 0xFF606060);
        }
        int hxp = left + 1 + (int) ((w - 2) * frac(peakHoldDb));
        if (peakHoldDb > -59) g.fill(hxp - 1, y + 1, hxp + 1, y + 10, 0xFFFFFFFF);
        int gx = left + 1 + (int) ((w - 2) * frac(gateDb));
        g.fill(gx, y - 1, gx + 1, y + 12, 0xFF4090FF);
    }

    static boolean hovered(int left, int y, int w, int mouseX, int mouseY) {
        return mouseX >= left && mouseX < left + w && mouseY >= y && mouseY < y + 11;
    }

    /** 悬停提示：峰值保持和门限。 */
    Component tooltip(double gateDb) {
        return Component.translatable("gui.riffcraft.meter_tip", String.format("%.0f", peakHoldDb), String.format("%.0f", gateDb));
    }

    static float frac(double db) {
        return (float) Math.max(0, Math.min(1, (db + 60) / 60));
    }
}
