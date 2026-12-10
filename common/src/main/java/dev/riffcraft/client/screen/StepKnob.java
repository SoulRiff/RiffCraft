package dev.riffcraft.client.screen;

import dev.riffcraft.ui.KnobMath;
import dev.riffcraft.ui.PanelLayout;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.IntConsumer;

/**
 * 整数档位的面板旋钮（录音台的速度 40–240、小节数 1–32）：外观同 {@link PanelKnob}，上下拖动转动、滚轮每格 ±1。
 * 用户刚动过的 1 秒内显示本地值，之后跟着服务器的状态走（{@link #sync}）。
 */
public class StepKnob extends AbstractWidget {
    private final PanelLayout.Knob knob;
    private final int px, py, s, min, max;
    private final IntConsumer onChange;
    private float turn;            // 0..1，拖动时的连续位置
    private int value;
    private long touchedAt;

    public StepKnob(PanelLayout.Knob knob, RecordingDeskLayout.Rect box, int panelX, int panelY, int scale, Component label,
                    int min, int max, IntConsumer onChange) {
        super(box.x(), box.y(), box.w(), box.h(), label);
        this.knob = knob;
        this.px = panelX;
        this.py = panelY;
        this.s = scale;
        this.min = min;
        this.max = max;
        this.onChange = onChange;
        this.value = min;
    }

    public int value() { return value; }

    public void sync(int v, long nowMs) {
        if (nowMs - touchedAt <= 1000) return;
        value = Math.max(min, Math.min(max, v));
        turn = (float) (value - min) / (max - min);
    }

    private void set(int v) {
        touchedAt = System.currentTimeMillis();
        v = Math.max(min, Math.min(max, v));
        if (v == value) return;
        value = v;
        onChange.accept(v);
    }

    @Override
    protected void onDrag(double mx, double my, double dx, double dy) {
        turn = KnobMath.drag(turn, dy);
        set(min + Math.round(turn * (max - min)));
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (!isMouseOver(mx, my)) return false;
        set(value + (int) Math.signum(sy));
        turn = (float) (value - min) / (max - min);
        return true;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float pt) {
        PanelView.drawKnob(g, knob, (float) (value - min) / (max - min), px, py, s, active && isHoveredOrFocused());
        if (!active) g.fill(getX(), getY(), getX() + width, getY() + height, 0x80181818);
        if (isHovered()) {
            g.renderTooltip(net.minecraft.client.Minecraft.getInstance().font, getMessage().copy().append(": " + value), mouseX, mouseY);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, getMessage().copy().append(" " + value));
    }
}
