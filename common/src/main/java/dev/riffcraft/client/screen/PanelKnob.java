package dev.riffcraft.client.screen;

import dev.riffcraft.ui.KnobMath;
import dev.riffcraft.ui.PanelLayout;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/** 面板上的旋钮：上下拖动转动、滚轮微调、双击恢复缺省；悬停显示 0–10 读数。 */
public class PanelKnob extends AbstractWidget {
    private final PanelLayout layout;
    private final PanelLayout.Knob knob;
    private final int px, py, s;
    private final float def;
    private final Consumer<Float> onChange;
    private final Component label;
    private float value;
    private long lastClick;

    public PanelKnob(PanelLayout layout, PanelLayout.Knob knob, int panelX, int panelY, int scale, Component label, float value, float def, Consumer<Float> onChange) {
        super(panelX + (int) ((knob.u() - knob.r() - 1) * scale), panelY + (int) ((knob.v() - knob.r() - 1) * scale),
                (int) ((knob.r() + 1) * 2 * scale), (int) ((knob.r() + 1) * 2 * scale), label);
        this.layout = layout;
        this.knob = knob;
        this.px = panelX;
        this.py = panelY;
        this.s = scale;
        this.label = label;
        this.value = value;
        this.def = def;
        this.onChange = onChange;
    }

    public Component label() { return label; }
    public float value() { return value; }
    public PanelLayout.Knob knob() { return knob; }

    private void set(float v) {
        if (v == value) return;
        value = v;
        onChange.accept(v);
    }

    @Override
    public void onClick(double mx, double my) {
        long now = System.currentTimeMillis();
        if (now - lastClick < 300) set(def);          // 双击：恢复缺省
        lastClick = now;
    }

    @Override
    protected void onDrag(double mx, double my, double dx, double dy) {
        set(KnobMath.drag(value, dy));
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (!isMouseOver(mx, my)) return false;
        set(KnobMath.scroll(value, sy));
        return true;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float pt) {
        PanelView.drawKnob(g, layout, knob, value, px, py, s, isHoveredOrFocused());
        if (isHovered()) {
            g.renderTooltip(net.minecraft.client.Minecraft.getInstance().font,
                    label.copy().append(": " + KnobMath.dial(value)), mouseX, mouseY);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, label.copy().append(" " + KnobMath.dial(value)));
    }
}
