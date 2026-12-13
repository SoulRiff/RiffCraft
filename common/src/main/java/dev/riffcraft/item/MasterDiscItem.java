package dev.riffcraft.item;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.jam.disc.MasterDisc;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * 母带唱片：一首歌的只读快照（数据组件 {@code riffcraft:master_disc} 只存快照 UUID 和摘要）。
 * 不带原版的 JukeboxPlayable，所以放不进原版唱片机，只能放进唱机。
 */
public class MasterDiscItem extends Item {
    public MasterDiscItem(Properties props) {
        super(props);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        MasterDisc d = stack.get(ModRegistry.MASTER_DISC_DATA.get());
        if (d != null) tooltip.addAll(d.tooltip());
    }
}
