package dev.riffcraft.testsupport;

import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;

import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.function.Supplier;

/**
 * 测试里造本模组的方块、方块实体类型（不注册）：原版引导后注册表已冻结，Block / BlockEntityType 的构造函数要建
 * "侵入式持有者"会抛异常。这里临时解冻、造好、再冻回去；造出来的对象不在注册表里，只用来拿真实的方块状态
 * （属性、setValue、instanceof）和方块实体的存读档。
 */
public final class TestBlocks {
    private TestBlocks() {}

    public static <B extends Block> B block(Supplier<B> factory) { return thawed(BuiltInRegistries.BLOCK, factory); }

    public static <T extends BlockEntityType<?>> T blockEntityType(Supplier<T> factory) {
        return thawed(BuiltInRegistries.BLOCK_ENTITY_TYPE, factory);
    }

    private static synchronized <T> T thawed(Registry<?> registry, Supplier<T> factory) {
        MappedRegistry<?> reg = (MappedRegistry<?>) registry;
        try {
            Field frozen = MappedRegistry.class.getDeclaredField("frozen");
            Field holders = MappedRegistry.class.getDeclaredField("unregisteredIntrusiveHolders");
            frozen.setAccessible(true);
            holders.setAccessible(true);
            Object oldFrozen = frozen.get(reg), oldHolders = holders.get(reg);
            frozen.set(reg, false);
            holders.set(reg, new IdentityHashMap<>());
            try {
                return factory.get();
            } finally {
                frozen.set(reg, oldFrozen);
                holders.set(reg, oldHolders);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot thaw " + registry.key() + " for a test object", e);
        }
    }
}
