package dev.riffcraft.item;

import dev.riffcraft.ModRegistry;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * 背带：16 种颜色（和羊毛一一对应）。
 * 装法一：一只手拿背带、另一只手拿吉他，右键 → 装上（吉他原来有背带就换下来放回物品栏）。
 * 装法二：物品栏里拿着背带右键吉他（见 GuitarItem）。
 */
public class StrapItem extends Item {
    private final DyeColor color;

    public StrapItem(Properties props, DyeColor color) {
        super(props);
        this.color = color;
    }

    public DyeColor color() { return color; }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack strap = player.getItemInHand(hand);
        ItemStack guitar = player.getItemInHand(hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        if (!(guitar.getItem() instanceof GuitarItem g) || g.isLegacy()) {
            if (!level.isClientSide) player.displayClientMessage(Component.translatable("message.riffcraft.strap_hint"), true);
            return InteractionResultHolder.fail(strap);
        }
        if (!level.isClientSide) {
            var r = StrapSwap.swap(guitar.get(ModRegistry.STRAP.get()), color, strap.getCount());
            guitar.set(ModRegistry.STRAP.get(), r.newGuitarStrap());
            strap.shrink(1);
            DyeColor old = r.toCursor() != null ? r.toCursor() : r.toInventory();
            if (old != null) {
                ItemStack back = new ItemStack(ModRegistry.STRAPS.get(old).get());
                if (!player.getInventory().add(back)) player.drop(back, false);
            }
            level.playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.BUNDLE_INSERT,
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.8f, 1.0f);
        }
        return InteractionResultHolder.sidedSuccess(strap, level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.riffcraft.strap_hint").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
    }
}
