package dev.riffcraft.item;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.client.ClientAccess;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;

public class PedalItem extends Item {
    private final dev.riffcraft.api.PedalDefinition type;

    /** 附属模组用自己的 {@link dev.riffcraft.api.PedalDefinition} 注册效果器物品。 */
    public PedalItem(dev.riffcraft.api.PedalDefinition type, Properties props) {
        super(props);
        this.type = type;
    }

    public dev.riffcraft.api.PedalDefinition type() { return type; }

    public static PedalSettings settings(ItemStack stack) {
        if (!(stack.getItem() instanceof PedalItem p)) return null;
        return stack.getOrDefault(ModRegistry.PEDAL_SETTINGS.get(), PedalSettings.defaults(p.type));
    }

    /** 右键方块顶面：把效果器放在地上（效果器板自己的右键逻辑优先，会先装上板）。 */
    @Override
    public net.minecraft.world.InteractionResult useOn(net.minecraft.world.item.context.UseOnContext ctx) {
        if (ctx.getClickedFace() != net.minecraft.core.Direction.UP || ctx.getPlayer() == null) return net.minecraft.world.InteractionResult.PASS;
        Level level = ctx.getLevel();
        var place = new net.minecraft.world.item.context.BlockPlaceContext(ctx);
        if (!place.canPlace()) return net.minecraft.world.InteractionResult.FAIL;
        var pos = place.getClickedPos();
        var state = ModRegistry.PEDAL_BLOCK.get().defaultBlockState()
                .setValue(dev.riffcraft.block.PedalBlock.FACING, ctx.getHorizontalDirection().getOpposite());
        if (!state.canSurvive(level, pos)) return net.minecraft.world.InteractionResult.FAIL;
        if (!level.isClientSide) {
            level.setBlock(pos, state, 3);
            if (level.getBlockEntity(pos) instanceof dev.riffcraft.block.PedalBlockEntity be) be.setPedal(ctx.getItemInHand());
            level.playSound(null, pos, net.minecraft.sounds.SoundEvents.METAL_PLACE, net.minecraft.sounds.SoundSource.BLOCKS, 0.8f, 1.2f);
            if (!ctx.getPlayer().getAbilities().instabuild) ctx.getItemInHand().shrink(1);
        }
        return net.minecraft.world.InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide) ClientAccess.openPedalScreen(hand);
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        PedalSettings s = settings(stack);
        tooltip.add(Component.translatable(s.on() ? "tooltip.riffcraft.on" : "tooltip.riffcraft.off")
                .withStyle(s.on() ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY));
        for (int i = 0; i < type.knobCount(); i++) {
            int pct = Math.round(s.knob(i, type.defaultValue(i)) * 10f);
            tooltip.add(Component.translatable(type.knobKey(i)).append(": " + pct + "/10").withStyle(ChatFormatting.GRAY));
        }
        tooltip.add(Component.translatable("tooltip.riffcraft.pedal_hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
