package dev.riffcraft.client.screen;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/**
 * 面板上的轻触键：键的样子画在面板贴图里，这里只是点击区 + 叠加层（悬停描边、按下变暗、点亮的颜色、不可用时压暗）。
 * 不可用（active = false）时不响应点击，但悬停仍显示说明。
 */
public class PanelKey extends AbstractWidget {
    private final Runnable onPress;
    private Component label;
    private int litColor;          // 0 = 不亮；否则是半透明的 argb
    private long pressedAt;

    public PanelKey(RecordingDeskLayout.Rect r, Component label, Runnable onPress) {
        super(r.x(), r.y(), r.w(), r.h(), label);
        this.label = label;
        this.onPress = onPress;
        setTooltip(Tooltip.create(label));
    }

    /** 换说明（例如录音键在录音中变成"停止录音"）。没变就不重建提示。 */
    public void setLabel(Component c) {
        if (c.equals(label)) return;
        label = c;
        setMessage(c);
        setTooltip(Tooltip.create(c));
    }

    /** 点亮（静音 / 独奏键按下的状态）：argb 半透明颜色，0 = 不亮。 */
    public void setLit(int argb) { litColor = argb; }

    @Override
    public void onClick(double mx, double my) {
        pressedAt = System.currentTimeMillis();
        onPress.run();
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float pt) {
        int x0 = getX(), y0 = getY(), x1 = x0 + width, y1 = y0 + height;
        if (litColor != 0) g.fill(x0 + 1, y0 + 1, x1 - 1, y1 - 1, litColor);
        if (!active) {
            g.fill(x0, y0, x1, y1, 0xA0181818);
            return;
        }
        if (System.currentTimeMillis() - pressedAt < 120) g.fill(x0, y0, x1, y1, 0x60000000);
        if (isHoveredOrFocused()) g.renderOutline(x0, y0, width, height, 0xA0FFFFFF);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, label);
    }
}
