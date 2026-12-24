package dev.riffcraft.guide;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.advancements.critereon.ContextAwarePredicate;
import net.minecraft.advancements.critereon.EntityPredicate;
import net.minecraft.advancements.critereon.SimpleCriterionTrigger;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;

/** 新手指南里程碑触发器：条件只有一个 id，服务端在对应事件点调用 {@link #trigger}。 */
public class MilestoneTrigger extends SimpleCriterionTrigger<MilestoneTrigger.Instance> {
    @Override
    public Codec<Instance> codec() {
        return Instance.CODEC;
    }

    public void trigger(ServerPlayer player, String id) {
        trigger(player, inst -> inst.matches(id));
    }

    public record Instance(Optional<ContextAwarePredicate> player, String id) implements SimpleInstance {
        public static final Codec<Instance> CODEC = RecordCodecBuilder.create(i -> i.group(
                EntityPredicate.ADVANCEMENT_CODEC.optionalFieldOf("player").forGetter(Instance::player),
                Codec.STRING.fieldOf("id").forGetter(Instance::id)
        ).apply(i, Instance::new));

        public boolean matches(String other) {
            return id.equals(other);
        }
    }
}
