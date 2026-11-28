package dev.riffcraft.entity;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.riffcraft.signal.CableEnd;
import dev.riffcraft.signal.Jack;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

import java.util.Optional;

/** CableEnd 的存档 / 网络 / NBT 编解码（放在 Minecraft 侧，signal 包保持纯逻辑）。 */
public final class CableCodecs {
    private CableCodecs() {}

    public static final Codec<CableEnd> END = RecordCodecBuilder.create(i -> i.group(
            Codec.LONG.fieldOf("pos").forGetter(CableEnd::pos),
            Codec.STRING.xmap(Jack::valueOf, Jack::name).fieldOf("jack").forGetter(CableEnd::jack),
            UUIDUtil.CODEC.optionalFieldOf("player").forGetter(CableEnd::player),
            UUIDUtil.CODEC.optionalFieldOf("guitar").forGetter(CableEnd::guitar)
    ).apply(i, CableEnd::new));

    public static final StreamCodec<ByteBuf, CableEnd> END_STREAM = StreamCodec.composite(
            ByteBufCodecs.VAR_LONG, CableEnd::pos,
            ByteBufCodecs.VAR_INT.map(i -> Jack.values()[i], Jack::ordinal), CableEnd::jack,
            ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), CableEnd::player,
            ByteBufCodecs.optional(UUIDUtil.STREAM_CODEC), CableEnd::guitar,
            CableEnd::new);

    public static CompoundTag toTag(CableEnd e) {
        CompoundTag t = new CompoundTag();
        t.putLong("pos", e.pos());
        t.putString("jack", e.jack().name());
        e.player().ifPresent(u -> t.putUUID("player", u));
        e.guitar().ifPresent(u -> t.putUUID("guitar", u));
        return t;
    }

    public static Optional<CableEnd> fromTag(CompoundTag t) {
        if (!t.contains("jack")) return Optional.empty();
        try {
            Jack j = Jack.valueOf(t.getString("jack"));
            return Optional.of(new CableEnd(t.getLong("pos"), j,
                    t.hasUUID("player") ? Optional.of(t.getUUID("player")) : Optional.empty(),
                    t.hasUUID("guitar") ? Optional.of(t.getUUID("guitar")) : Optional.empty()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
