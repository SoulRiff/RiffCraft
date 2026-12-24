package dev.riffcraft.client.screen;

import dev.riffcraft.ui.KnobMath;
import dev.riffcraft.ui.PanelLayout;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.IntConsumer;
import java.util.function.LongSupplier;

/**
 * 整数档位的面板旋钮（录音台的速度 40–240、小节数 1–32）：外观同 {@link PanelKnob}，上下拖动转动、滚轮每格 ±1。
 * knob 为 null 时不画旋钮，只是一块可拖、可滚的区域（J3 紧凑面板：直接在 BPM / 小节数码管上拖或滚，数字由界面画）。
 * 用户刚动过的 1 秒内显示本地值，之后跟着服务器的状态走（{@link #sync}）。
 */
public class StepKnob extends AbstractWidget {
    private final PanelLayout.Knob knob;
    private final int px, py, s, min, max;
    private final IntConsumer onChange;
    private final LongSupplier clock;
    private float turn;            // 0..1，拖动时的连续位置
    private int value;
    private long touchedAt = Long.MIN_VALUE / 2;   // 从没动过（nanoTime 换算的毫秒可能是负数，不能用 0）

    public StepKnob(PanelLayout.Knob knob, RecordingDeskLayout.Rect box, int panelX, int panelY, int scale, Component label,
                    int min, int max, IntConsumer onChange) {
        this(knob, box, panelX, panelY, scale, label, min, max, onChange, dev.riffcraft.jam.client.DeskClient::nowMs);
    }

    StepKnob(PanelLayout.Knob knob, RecordingDeskLayout.Rect box, int panelX, int panelY, int scale, Component label,
             int min, int max, IntConsumer onChange, LongSupplier clock) {
        super(box.x(), box.y(), box.w(), box.h(), label);
        this.clock = clock;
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

    /** 服务器的值：用户刚动过（1 秒内，与 set 同一个时钟）时不覆盖。 */
    public void sync(int v) {
        if (clock.getAsLong() - touchedAt <= 1000) return;
        value = Math.max(min, Math.min(max, v));
        turn = (float) (value - min) / (max - min);
    }

    /** 用户转了旋钮。 */
    void set(int v) {
        touchedAt = clock.getAsLong();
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
        if (knob != null) PanelView.drawKnob(g, knob, (float) (value - min) / (max - min), px, py, s, active && isHoveredOrFocused());
        else if (active && isHoveredOrFocused()) g.renderOutline(getX(), getY(), width, height, 0xA0FFFFFF);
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
