package dev.riffcraft.item;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.block.JackHost;
import dev.riffcraft.entity.CableEntity;
import dev.riffcraft.signal.CableEnd;
import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import dev.riffcraft.signal.JackRules;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 连接线。右键一个插口插上一头，再右键另一个插口插上另一头，生成看得见的线。
 * 副手拿着吉他时右键空气 = 插在吉他上；潜行右键空气 = 拔掉已经插上的那一头。
 */
public class CableItem extends Item {
    private final CableType type;

    public CableItem(CableType type, Properties props) {
        super(props);
        this.type = type;
    }

    public CableType type() { return type; }

    /**
     * 用 onItemUseFirst 而不是 useOn：效果器、箱头、效果器板自己的右键（踩开关、开界面）会先吃掉点击，
     * NeoForge 在任何方块交互之前调用 onItemUseFirst，这样拿着线右键插口才能插上。
     */
    // 不加 @Override：common 按原版编译，原版 Item 没有这个方法；NeoForge 的 IItemExtension 同名同签名，运行时照样覆盖它
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos clicked = ctx.getClickedPos();
        BlockState state = level.getBlockState(clicked);
        if (!(state.getBlock() instanceof JackHost host) || ctx.getPlayer() == null) return InteractionResult.PASS;
        Jack jack = host.pickJack(state, clicked, ctx.getClickLocation(), type);
        if (jack == null) {
            if (!level.isClientSide) msg(ctx.getPlayer(), Component.translatable("message.riffcraft.cable_no_jack").withStyle(ChatFormatting.YELLOW));
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        BlockPos master = host.masterPos(state, clicked);
        if (!level.isClientSide) plug(level, ctx.getPlayer(), ctx.getItemInHand(), CableEnd.block(master.asLong(), jack));
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide) {
            if (player.isSecondaryUseActive()) {
                stack.remove(ModRegistry.CABLE_START.get());
                msg(player, Component.translatable("message.riffcraft.cable_cleared"));
            } else if (player.getOffhandItem().getItem() instanceof GuitarItem) {
                plug(level, player, stack, CableEnd.guitar(player.getUUID(), GuitarItem.ensureId(player.getOffhandItem())));
            } else {
                msg(player, Component.translatable("message.riffcraft.cable_hint"));
            }
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    private void plug(Level level, Player player, ItemStack stack, CableEnd end) {
        Optional<Vec3> here = CableEntity.endPosition(level, end);
        if (here.isEmpty()) return;
        if (!isFree(level, end, here.get())) {
            msg(player, Component.translatable("message.riffcraft.cable_occupied", name(level, end)).withStyle(ChatFormatting.YELLOW));
            return;
        }
        CableEnd start = stack.get(ModRegistry.CABLE_START.get());
        Optional<Vec3> startPos = CableEntity.endPosition(level, start);
        // 起点插上之后可能被别的线占了（另一卷线或另一位玩家）：重新检查，避免两根线插同一个插口
        if (start != null && startPos.isPresent() && !start.equals(end) && !isFree(level, start, startPos.get())) {
            stack.remove(ModRegistry.CABLE_START.get());
            msg(player, Component.translatable("message.riffcraft.cable_occupied", name(level, start)).withStyle(ChatFormatting.YELLOW));
            return;
        }
        if (start == null || startPos.isEmpty()) {
            stack.set(ModRegistry.CABLE_START.get(), end);
            msg(player, Component.translatable("message.riffcraft.cable_first", name(level, end)));
            return;
        }
        if (start.equals(end) || (start.isPlayer() && end.isPlayer())) return;
        if (!JackRules.canConnect(type, start.jack(), end.jack())) {
            msg(player, Component.translatable("message.riffcraft.cable_wrong", name(level, start), name(level, end)).withStyle(ChatFormatting.YELLOW));
            return;
        }
        if (startPos.get().distanceTo(here.get()) > type.maxLength()) {
            msg(player, Component.translatable("message.riffcraft.cable_too_far", (int) type.maxLength()).withStyle(ChatFormatting.YELLOW));
            return;
        }
        // 输出 → 输入：A 永远是输出端
        boolean startIsOut = start.jack() == Jack.OUT || start.jack() == Jack.SPEAKER_OUT;
        CableEntity cable = CableEntity.create(level, startIsOut ? start : end, startIsOut ? end : start, type);
        Vec3 mid = startPos.get().add(here.get()).scale(0.5);
        cable.setPos(mid.x, mid.y - 0.3, mid.z);
        level.addFreshEntity(cable);
        stack.remove(ModRegistry.CABLE_START.get());
        if (!player.getAbilities().instabuild) stack.shrink(1);
        msg(player, Component.translatable("message.riffcraft.cable_done", name(level, startIsOut ? start : end), name(level, startIsOut ? end : start)));
    }

    /** 附近已有的线是否占用了这个插口。 */
    public static boolean isFree(Level level, CableEnd end, Vec3 near) {
        List<CableEntity> cables = level.getEntitiesOfClass(CableEntity.class, new AABB(near, near).inflate(24));
        for (CableEntity c : cables) if (c.uses(end)) return false;
        return true;
    }

    /** 用于提示的名字："<设备名> 的 <插口>"。 */
    public static Component name(Level level, CableEnd e) {
        if (e.isPlayer()) return Component.translatable("jack.riffcraft.guitar");
        BlockState s = level.getBlockState(BlockPos.of(e.pos()));
        return Component.translatable("jack.riffcraft.of", s.getBlock().getName(),
                Component.translatable("jack.riffcraft." + e.jack().name().toLowerCase()));
    }

    private static void msg(Player p, Component c) { p.displayClientMessage(c, true); }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.riffcraft.cable_length", (int) type.maxLength()).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(type.speaker() ? "tooltip.riffcraft.cable_speaker" : "tooltip.riffcraft.cable_instrument").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.riffcraft.cable_hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
