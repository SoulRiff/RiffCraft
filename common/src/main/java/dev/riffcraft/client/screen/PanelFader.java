package dev.riffcraft.client.screen;

import dev.riffcraft.ui.KnobMath;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 面板上的竖推子：推子槽画在面板贴图里，这里画推子帽。点 / 拖到哪里就是哪里，滚轮每格 1%。
 * 值 0..1；用户刚动过的 1 秒内显示本地值，之后跟着服务器的状态走（{@link #sync}）。
 * 动手时刻和 sync 用同一个时钟（默认 DeskClient.nowMs，本机单调毫秒）。
 */
public class PanelFader extends AbstractWidget {
    private final int s;
    private final Consumer<Float> onChange;
    private final LongSupplier clock;
    private float value;
    private long touchedAt = Long.MIN_VALUE / 2;   // 从没动过（nanoTime 换算的毫秒可能是负数，不能用 0）

    public PanelFader(RecordingDeskLayout.Rect r, int scale, Component label, Consumer<Float> onChange) {
        this(r, scale, label, onChange, dev.riffcraft.jam.client.DeskClient::nowMs);
    }

    PanelFader(RecordingDeskLayout.Rect r, int scale, Component label, Consumer<Float> onChange, LongSupplier clock) {
        super(r.x(), r.y(), r.w(), r.h(), label);
        this.s = scale;
        this.onChange = onChange;
        this.clock = clock;
    }

    public float value() { return value; }

    /** 服务器的值：用户刚动过（1 秒内）时不覆盖，免得推子被旧状态拽回去。 */
    public void sync(float v) {
        if (clock.getAsLong() - touchedAt > 1000) value = KnobMath.sanitize(v);
    }

    /** 用户动了推子。 */
    void set(float v) {
        touchedAt = clock.getAsLong();
        v = KnobMath.sanitize(v);
        if (v == value) return;
        value = v;
        onChange.accept(v);
    }

    /** 推子帽中心能走的范围：上下各留半个帽高。 */
    private float fromMouse(double my) {
        int cap = 3 * s, top = getY() + cap / 2, span = height - cap;
        return 1f - (float) ((my - top) / Math.max(1, span));
    }

    @Override
    public void onClick(double mx, double my) { set(fromMouse(my)); }

    @Override
    protected void onDrag(double mx, double my, double dx, double dy) { set(fromMouse(my)); }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (!isMouseOver(mx, my)) return false;
        set(KnobMath.scroll(value, sy));
        return true;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float pt) {
        int cap = 3 * s, capW = width - 4 * s;
        int cy = getY() + Math.round((1f - value) * (height - cap));
        int x0 = getX() + (width - capW) / 2;
        int body = active ? 0xFFE8E8E2 : 0xFF7A7A76, line = active ? 0xFF202020 : 0xFF3A3A3A;
        g.fill(x0, cy, x0 + capW, cy + cap, body);
        g.fill(x0, cy + cap - s, x0 + capW, cy + cap, 0xFF000000 | ((body & 0xFEFEFE) >> 1));   // 下沿阴影
        g.fill(x0, cy + s, x0 + capW, cy + 2 * s, line);                                          // 帽上的指示线
        if (active && isHovered()) g.renderOutline(x0 - 1, cy - 1, capW + 2, cap + 2, 0xA0FFFFFF);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, getMessage().copy().append(" " + KnobMath.dial(value)));
    }
}
