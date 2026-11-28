package dev.riffcraft.api;

import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * 装着效果器的方块实体（地上的效果器、效果器板……）。信号路径经过这个方块时，
 * 客户端按返回的顺序把其中的效果器物品（{@code PedalItem}）展开进信号链。
 * 附属模组的设备：方块实现 {@link dev.riffcraft.block.JackHost}（节点类型 PEDAL），方块实体实现本接口即可串进链里。
 */
public interface PedalHost {
    /** 按信号顺序的效果器物品（空格子给 {@link ItemStack#EMPTY}）。 */
    List<ItemStack> chainPedals();
}
