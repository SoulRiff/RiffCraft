package dev.riffcraft.client.render;

import dev.riffcraft.audio.dsp.Notes;
import dev.riffcraft.audio.dsp.TunerReadout;
import dev.riffcraft.client.ClientAudio;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** 调音表 HUD：演奏中链里有打开的调音表时，在屏幕中上方显示音名和音分指针（±50 音分）。 */
public final class TunerHud {
    private TunerHud() {}

    private static float shownCents;

    public static void render(GuiGraphics g, DeltaTracker dt) {
        if (!ClientAudio.isPlaying() || !TunerReadout.active()) return;
        Minecraft mc = Minecraft.getInstance();
        int cx = g.guiWidth() / 2, y = 18;
        int w = 101, x0 = cx - w / 2;
        g.fill(x0 - 4, y - 4, x0 + w + 4, y + 26, 0xC0101010);
        float hz = TunerReadout.hz();
        if (hz <= 0) {
            g.drawCenteredString(mc.font, "-", cx, y, 0xFF808080);
            return;
        }
        float c = Notes.cents(hz);
        shownCents += (c - shownCents) * 0.3f;          // 平滑一点，指针不乱跳
        boolean inTune = Math.abs(c) <= 3;
        int col = inTune ? 0xFF40FF60 : Math.abs(c) <= 15 ? 0xFFFFD040 : 0xFFFF5040;
        g.drawCenteredString(mc.font, Notes.name(hz), cx, y, col);
        int by = y + 14;
        g.fill(x0, by + 3, x0 + w, by + 4, 0xFF606060);
        for (int i = 0; i <= 10; i++) {
            int tx = x0 + i * 10;
            g.fill(tx, by + (i == 5 ? 0 : 2), tx + 1, by + 6, i == 5 ? 0xFFFFFFFF : 0xFF909090);
        }
        int px = x0 + 50 + Math.round(Math.max(-50, Math.min(50, shownCents)));
        g.fill(px - 1, by - 1, px + 2, by + 8, col);
    }
}
