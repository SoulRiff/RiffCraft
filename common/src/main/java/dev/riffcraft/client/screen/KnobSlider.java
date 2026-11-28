package dev.riffcraft.client.screen;

import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/** 0-10 刻度的旋钮滑条。 */
public class KnobSlider extends AbstractSliderButton {
    private final Component label;
    private final Consumer<Float> onChange;

    public KnobSlider(int x, int y, int w, Component label, float value, Consumer<Float> onChange) {
        super(x, y, w, 20, Component.empty(), value);
        this.label = label;
        this.onChange = onChange;
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        setMessage(label.copy().append(String.format(": %.1f", value * 10)));
    }

    @Override
    protected void applyValue() {
        onChange.accept((float) value);
    }
}
