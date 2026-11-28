package dev.riffcraft.item;

import dev.riffcraft.ModRegistry;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * 吉他琴弦（一套 6 根，铁制，不分牌子）。
 * 上弦：一只手拿琴弦、另一只手拿吉他右键；或在物品栏里拿着琴弦右键点吉他。没磨完也可以随时换新弦。
 */
public class StringsItem extends Item {
    public StringsItem(Properties props) {
        super(props);
    }

    /** 给这把吉他换上一套新弦（满耐久），返回是否换了。旧版吉他不用弦。 */
    public static boolean restring(ItemStack guitar) {
        if (!(guitar.getItem() instanceof GuitarItem g) || g.isLegacy()) return false;
        guitar.set(ModRegistry.STRINGS.get(), StringRules.MAX_LIFE);
        return true;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack strings = player.getItemInHand(hand);
        ItemStack guitar = player.getItemInHand(hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        if (!(guitar.getItem() instanceof GuitarItem g) || g.isLegacy()) {
            if (!level.isClientSide) player.displayClientMessage(Component.translatable("message.riffcraft.strings_hint"), true);
            return InteractionResultHolder.fail(strings);
        }
        if (!level.isClientSide) {
            restring(guitar);
            if (!player.getAbilities().instabuild) strings.shrink(1);
            level.playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.CHAIN_PLACE,
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.7f, 1.6f);
            player.displayClientMessage(Component.translatable("message.riffcraft.strings_on"), true);
        }
        return InteractionResultHolder.sidedSuccess(strings, level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.riffcraft.strings_hint").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
    }
}
