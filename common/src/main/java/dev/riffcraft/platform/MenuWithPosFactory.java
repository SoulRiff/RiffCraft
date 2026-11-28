package dev.riffcraft.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;

/** 打开界面时由服务端写入（方块位置, 槽位提示）的菜单工厂。 */
@FunctionalInterface
public interface MenuWithPosFactory<M extends AbstractContainerMenu> {
    M create(int containerId, Inventory inv, BlockPos pos, int slotsHint);
}
