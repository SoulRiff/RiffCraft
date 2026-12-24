package dev.riffcraft.client.render;

import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.record.ArmClient;
import dev.riffcraft.jam.record.ArmDot;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** 录音 HUD 点：左下角（聊天框之上）。绿 = 可录音，红闪 = 预备拍，红 = 录音中，灰 = 上传中，黄 = 别人在录；没预留位不显示。 */
public final class RecordHud {
    private RecordHud() {}

    static final int X = 4, FROM_BOTTOM = 30, SIZE = 10;

    public static void render(GuiGraphics g, DeltaTracker dt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.getDebugOverlay().showDebugScreen()) return;
        ArmDot.State st = ArmClient.dot();
        if (!ArmDot.lit(st, DeskClient.nowMs()) && st != ArmDot.State.COUNT_IN) return;
        int y = g.guiHeight() - FROM_BOTTOM;
        if (ArmDot.lit(st, DeskClient.nowMs())) {
            int c = ArmDot.color(st);
            g.fill(X - 1, y - 1, X + SIZE + 1, y + SIZE + 1, 0xFF000000);   // 1 px 黑色描边
            g.fill(X, y, X + SIZE, y + SIZE, c);
        }
        if (st == ArmDot.State.READY) {
            g.drawString(mc.font, Component.translatable("gui.riffcraft.hud.armed"), X + SIZE + 5, y + 1, ArmDot.READY_COLOR, true);
        }
    }
}
