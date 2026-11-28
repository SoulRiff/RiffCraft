package dev.riffcraft.item;

import dev.riffcraft.client.ClientAccess;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** 拨片。左手（副手）拿吉他、右手拿拨片时，右键开始/停止演奏。 */
public class PickItem extends Item {
    private final float mm;

    public PickItem(Properties props) {
        this(props, 0.60f);
    }

    public PickItem(Properties props, float mm) {
        super(props);
        this.mm = mm;
    }

    /** 厚度（毫米）。 */
    public float mm() { return mm; }

    /** 拨弦动画幅度倍数（不在拿拨片时为 1）。 */
    public static float forceOf(ItemStack stack) {
        return stack.getItem() instanceof PickItem p ? PickGauges.force(p.mm) : 1f;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, java.util.List<net.minecraft.network.chat.Component> tooltip,
                                net.minecraft.world.item.TooltipFlag flag) {
        tooltip.add(net.minecraft.network.chat.Component.translatable("tooltip.riffcraft.pick_gauge", String.format("%.2f", mm))
                .withStyle(net.minecraft.ChatFormatting.GRAY));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) ClientAccess.togglePlaying();
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }
}
