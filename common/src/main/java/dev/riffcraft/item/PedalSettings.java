package dev.riffcraft.item;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.ArrayList;
import java.util.List;

/** 效果器的开关状态和旋钮值，作为数据组件存在物品上。 */
public record PedalSettings(boolean on, List<Float> knobs) {
    public static final Codec<PedalSettings> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.fieldOf("on").forGetter(PedalSettings::on),
            Codec.FLOAT.listOf().fieldOf("knobs").forGetter(PedalSettings::knobs)
    ).apply(i, PedalSettings::new));

    public static final StreamCodec<ByteBuf, PedalSettings> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, PedalSettings::on,
            ByteBufCodecs.FLOAT.apply(ByteBufCodecs.list()), PedalSettings::knobs,
            PedalSettings::new);

    public PedalSettings {
        knobs = List.copyOf(knobs);
    }

    public static PedalSettings defaults(dev.riffcraft.api.PedalDefinition type) {
        List<Float> k = new ArrayList<>();
        for (int i = 0; i < type.knobCount(); i++) k.add(type.defaultValue(i));
        return new PedalSettings(true, k);
    }

    public float knob(int i, float fallback) {
        return i < knobs.size() ? knobs.get(i) : fallback;
    }

    public PedalSettings withOn(boolean value) {
        return new PedalSettings(value, knobs);
    }

    public PedalSettings withKnob(int index, float value, dev.riffcraft.api.PedalDefinition type) {
        List<Float> k = new ArrayList<>();
        for (int i = 0; i < type.knobCount(); i++) k.add(knob(i, type.defaultValue(i)));
        if (index >= 0 && index < k.size()) k.set(index, dev.riffcraft.ui.KnobMath.sanitize(value));
        return new PedalSettings(on, k);
    }
}
