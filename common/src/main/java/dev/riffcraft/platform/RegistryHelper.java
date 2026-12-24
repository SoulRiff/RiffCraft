package dev.riffcraft.platform;

import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.component.DataComponentType;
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

/** 注册入口（命名空间固定为本模组）。 */
public interface RegistryHelper {
    <T extends Block> Reg<T> block(String id, Supplier<T> factory);

    <T extends Item> Reg<T> item(String id, Supplier<T> factory);

    /** 方块对应的默认方块物品（同名）。 */
    Reg<BlockItem> blockItem(String id, Reg<? extends Block> block);

    <T> Reg<DataComponentType<T>> component(String id, UnaryOperator<DataComponentType.Builder<T>> builder);

    <T extends BlockEntity> Reg<BlockEntityType<T>> blockEntity(String id, Supplier<BlockEntityType<T>> factory);

    <T extends Entity> Reg<EntityType<T>> entity(String id, Supplier<EntityType<T>> factory);

    Reg<CreativeModeTab> tab(String id, Supplier<CreativeModeTab> factory);

    /** 进度触发器。 */
    <T extends CriterionTrigger<?>> Reg<T> trigger(String id, Supplier<T> factory);

    <M extends AbstractContainerMenu> Reg<MenuType<M>> menuWithPos(String id, MenuWithPosFactory<M> factory);
}
