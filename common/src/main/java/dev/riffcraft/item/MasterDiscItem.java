package dev.riffcraft.item;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.jam.disc.LabelColors;
import dev.riffcraft.jam.disc.MasterDisc;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * 母带唱片：一首歌的只读快照（数据组件 {@code riffcraft:master_disc} 只存快照 UUID 和摘要）。
 * 不带原版的 JukeboxPlayable，所以放不进原版唱片机，只能放进唱机。按住 Shift 看制作信息等二级信息（§19）。
 */
public class MasterDiscItem extends Item {
    public MasterDiscItem(Properties props) {
        super(props);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        MasterDisc d = stack.get(ModRegistry.MASTER_DISC_DATA.get());
        if (d == null) return;
        boolean shift = dev.riffcraft.platform.Platform.get().isClient() && ShiftKey.down();
        tooltip.addAll(d.tooltip(shift));
    }

    /** 染色：layer1（灰度标签层）乘上唱片的标签颜色；没有组件（创造物品栏）时用默认红。layer0 不染。 */
    public static int tint(ItemStack stack, int layer) {
        if (layer != 1) return -1;
        MasterDisc d = stack.get(ModRegistry.MASTER_DISC_DATA.get());
        return 0xFF000000 | (d == null ? LabelColors.DEFAULT_RGB : d.labelColor());
    }

    /** 只在客户端调用 Screen（悬停文字只在客户端生成）。 */
    private static final class ShiftKey {
        static boolean down() { return net.minecraft.client.gui.screens.Screen.hasShiftDown(); }
    }
}
