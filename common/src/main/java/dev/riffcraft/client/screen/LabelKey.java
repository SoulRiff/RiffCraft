package dev.riffcraft.client.screen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** 印字的键：自己画键帽和文字（面板贴图里没有画键的地方用），悬停、按下、压暗沿用 {@link PanelKey}。 */
public class LabelKey extends PanelKey {
    private final int rgb;

    public LabelKey(RecordingDeskLayout.Rect r, Component label, int rgb, Runnable onPress) {
        super(r, label, onPress);
        this.rgb = rgb;
        setTooltip(null);          // 字就印在键上，不用再弹一遍
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float pt) {
        var font = Minecraft.getInstance().font;
        PanelView.keyCap(g, new RecordingDeskLayout.Rect(getX(), getY(), width, height), rgb);
        String text = getMessage().getString();
        if (font.width(text) > width - 6) text = font.plainSubstrByWidth(text, Math.max(0, width - 6 - font.width("…"))) + "…";
        g.drawString(font, text, getX() + (width - font.width(text)) / 2, getY() + (height - 8) / 2, 0xFFE8E8E2, false);
        super.renderWidget(g, mouseX, mouseY, pt);
    }
}
