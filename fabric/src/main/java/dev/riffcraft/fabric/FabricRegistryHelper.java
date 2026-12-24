package dev.riffcraft.fabric;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.platform.MenuWithPosFactory;
import dev.riffcraft.platform.Reg;
import dev.riffcraft.platform.RegistryHelper;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerType;
import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;

import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** 立即 {@link Registry#register}：调用即注册，句柄马上可用。 */
final class FabricRegistryHelper implements RegistryHelper {
    /** 打开界面的额外数据，线格式与 NeoForge 一致：writeBlockPos + writeVarInt。 */
    record MenuPos(BlockPos pos, int slotsHint) {
        static final StreamCodec<RegistryFriendlyByteBuf, MenuPos> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, MenuPos::pos, ByteBufCodecs.VAR_INT, MenuPos::slotsHint, MenuPos::new);
    }

    private static <R, T extends R> Reg<T> reg(Registry<R> registry, String id, T value) {
        ResourceLocation rl = RiffCraft.id(id);
        T registered = Registry.register(registry, rl, value);
        return new Reg<>() {
            @Override public ResourceLocation id() { return rl; }
            @Override public T get() { return registered; }
        };
    }

    @Override public <T extends Block> Reg<T> block(String id, Supplier<T> factory) {
        return reg(BuiltInRegistries.BLOCK, id, factory.get());
    }

    @Override public <T extends Item> Reg<T> item(String id, Supplier<T> factory) {
        T item = factory.get();
        // 原版 Items.registerItem 的做法：方块物品登记到 Item.BY_BLOCK（拾取方块、方块 asItem 要用）
        if (item instanceof BlockItem bi) bi.registerBlocks(Item.BY_BLOCK, item);
        return reg(BuiltInRegistries.ITEM, id, item);
    }

    @Override public Reg<BlockItem> blockItem(String id, Reg<? extends Block> block) {
        return item(id, () -> new BlockItem(block.get(), new Item.Properties()));
    }

    @Override public <T> Reg<DataComponentType<T>> component(String id, UnaryOperator<DataComponentType.Builder<T>> builder) {
        return reg(BuiltInRegistries.DATA_COMPONENT_TYPE, id, builder.apply(DataComponentType.builder()).build());
    }

    @Override public <T extends BlockEntity> Reg<BlockEntityType<T>> blockEntity(String id, Supplier<BlockEntityType<T>> factory) {
        return reg(BuiltInRegistries.BLOCK_ENTITY_TYPE, id, factory.get());
    }

    @Override public <T extends Entity> Reg<EntityType<T>> entity(String id, Supplier<EntityType<T>> factory) {
        return reg(BuiltInRegistries.ENTITY_TYPE, id, factory.get());
    }

    @Override public Reg<CreativeModeTab> tab(String id, Supplier<CreativeModeTab> factory) {
        return reg(BuiltInRegistries.CREATIVE_MODE_TAB, id, factory.get());
    }

    @Override public <T extends CriterionTrigger<?>> Reg<T> trigger(String id, Supplier<T> factory) {
        return reg(BuiltInRegistries.TRIGGER_TYPES, id, factory.get());
    }

    @Override public <M extends AbstractContainerMenu> Reg<MenuType<M>> menuWithPos(String id, MenuWithPosFactory<M> factory) {
        MenuType<M> type = new ExtendedScreenHandlerType<M, MenuPos>(
                (cid, inv, data) -> factory.create(cid, inv, data.pos(), data.slotsHint()), MenuPos.CODEC);
        return reg(BuiltInRegistries.MENU, id, type);
    }
}
