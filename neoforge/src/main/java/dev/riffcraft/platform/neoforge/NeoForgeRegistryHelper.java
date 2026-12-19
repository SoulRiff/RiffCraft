package dev.riffcraft.platform.neoforge;

import dev.riffcraft.platform.MenuWithPosFactory;
import dev.riffcraft.platform.Reg;
import dev.riffcraft.platform.RegistryHelper;
import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.Registry;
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
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** 用 DeferredRegister 实现：注册在模组总线触发 RegisterEvent 时才真正发生。 */
final class NeoForgeRegistryHelper implements RegistryHelper {
    private final String modId;
    private final List<DeferredRegister<?>> registers = new ArrayList<>();
    private final DeferredRegister<Block> blocks;
    private final DeferredRegister<Item> items;
    private final DeferredRegister<DataComponentType<?>> components;
    private final DeferredRegister<BlockEntityType<?>> blockEntities;
    private final DeferredRegister<EntityType<?>> entities;
    private final DeferredRegister<CreativeModeTab> tabs;
    private final DeferredRegister<MenuType<?>> menus;
    private final DeferredRegister<CriterionTrigger<?>> triggers;

    NeoForgeRegistryHelper(String modId) {
        this.modId = modId;
        blocks = register(Registries.BLOCK);
        items = register(Registries.ITEM);
        components = register(Registries.DATA_COMPONENT_TYPE);
        blockEntities = register(Registries.BLOCK_ENTITY_TYPE);
        entities = register(Registries.ENTITY_TYPE);
        tabs = register(Registries.CREATIVE_MODE_TAB);
        menus = register(Registries.MENU);
        triggers = register(Registries.TRIGGER_TYPE);
    }

    private <T> DeferredRegister<T> register(ResourceKey<? extends Registry<T>> key) {
        DeferredRegister<T> r = DeferredRegister.create(key, modId);
        registers.add(r);
        return r;
    }

    void bind(IEventBus modBus) {
        for (DeferredRegister<?> r : registers) r.register(modBus);
    }

    private static <R, T extends R> Reg<T> reg(DeferredHolder<R, T> holder) {
        return new Reg<>() {
            @Override public ResourceLocation id() { return holder.getId(); }
            @Override public T get() { return holder.get(); }
        };
    }

    @Override public <T extends Block> Reg<T> block(String id, Supplier<T> factory) {
        return reg(blocks.register(id, factory));
    }

    @Override public <T extends Item> Reg<T> item(String id, Supplier<T> factory) {
        return reg(items.register(id, factory));
    }

    @Override public Reg<BlockItem> blockItem(String id, Reg<? extends Block> block) {
        return item(id, () -> new BlockItem(block.get(), new Item.Properties()));
    }

    @Override public <T> Reg<DataComponentType<T>> component(String id, UnaryOperator<DataComponentType.Builder<T>> builder) {
        return reg(components.register(id, () -> builder.apply(DataComponentType.builder()).build()));
    }

    @Override public <T extends BlockEntity> Reg<BlockEntityType<T>> blockEntity(String id, Supplier<BlockEntityType<T>> factory) {
        return reg(blockEntities.register(id, factory));
    }

    @Override public <T extends Entity> Reg<EntityType<T>> entity(String id, Supplier<EntityType<T>> factory) {
        return reg(entities.register(id, factory));
    }

    @Override public Reg<CreativeModeTab> tab(String id, Supplier<CreativeModeTab> factory) {
        return reg(tabs.register(id, factory));
    }

    @Override public <T extends CriterionTrigger<?>> Reg<T> trigger(String id, Supplier<T> factory) {
        return reg(triggers.register(id, factory));
    }

    @Override public <M extends AbstractContainerMenu> Reg<MenuType<M>> menuWithPos(String id, MenuWithPosFactory<M> factory) {
        return reg(menus.register(id, () -> IMenuTypeExtension.create(
                (cid, inv, buf) -> factory.create(cid, inv, buf.readBlockPos(), buf.readVarInt()))));
    }
}
