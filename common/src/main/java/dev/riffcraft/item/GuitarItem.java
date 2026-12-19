package dev.riffcraft.item;

import dev.riffcraft.ModRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * 吉他（电吉他和带拾音器的木吉他共用）。右键：开始/停止弹奏（读取声卡输入）。
 * 潜行右键效果器板或箱头：插线连接。潜行右键空气：拔掉所有线。
 */
public class GuitarItem extends Item {
    /** 潜行右键录音台 = 配对（原版潜行持物时不走方块自己的右键，所以放在物品这边）。 */
    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        var state = level.getBlockState(ctx.getClickedPos());
        Player player = ctx.getPlayer();
        if (player == null || !dev.riffcraft.block.RecordingDeskBlock.pairsOnUse(player.isSecondaryUseActive(), state.getBlock())) return super.useOn(ctx);
        if (!level.isClientSide) dev.riffcraft.block.RecordingDeskBlock.pair(level, state, ctx.getClickedPos(), player, ctx.getItemInHand());
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private final boolean acoustic;
    /** 目录条目；旧版物品（guitar_st 等）为 null。 */
    private final dev.riffcraft.catalog.GuitarEntry entry;

    /** 旧版物品（保留给旧存档，不在创造物品栏里）。 */
    public GuitarItem(Properties props, boolean acoustic) {
        super(props);
        this.acoustic = acoustic;
        this.entry = null;
    }

    public GuitarItem(Properties props, dev.riffcraft.catalog.GuitarEntry entry) {
        super(props);
        this.acoustic = entry.acoustic();
        this.entry = entry;
    }

    public dev.riffcraft.catalog.GuitarEntry entry() { return entry; }

    public boolean isLegacy() { return entry == null; }

    /** 上了弦（还有寿命）才能弹；旧版吉他不用弦。 */
    public static boolean strung(ItemStack stack) {
        if (!(stack.getItem() instanceof GuitarItem g)) return false;
        return g.isLegacy() || StringRules.playable(stack.get(ModRegistry.STRINGS.get()));
    }

    // 物品栏里的耐久条：琴弦磨损（满弦不显示）
    @Override
    public boolean isBarVisible(ItemStack stack) { return StringRules.barVisible(stack.get(ModRegistry.STRINGS.get())); }

    @Override
    public int getBarWidth(ItemStack stack) {
        Integer l = stack.get(ModRegistry.STRINGS.get());
        return StringRules.barWidth(l == null ? 0 : l);
    }

    @Override
    public int getBarColor(ItemStack stack) {
        Integer l = stack.get(ModRegistry.STRINGS.get());
        float f = l == null ? 0 : (float) l / StringRules.MAX_LIFE;
        return net.minecraft.util.Mth.hsvToRgb(f / 3f, 1f, 1f);
    }

    /** 这把琴的型号与配色：优先读物品上的 guitar_spec 组件（以后制琴会写入），否则取目录。 */
    public static dev.riffcraft.catalog.GuitarSpec spec(ItemStack stack) {
        var s = stack.get(ModRegistry.GUITAR_SPEC.get());
        if (s != null) return s;
        return stack.getItem() instanceof GuitarItem g && g.entry != null
                ? new dev.riffcraft.catalog.GuitarSpec(g.entry.modelId(), g.entry.colorId()) : null;
    }

    /** 这把吉他的唯一 id（第一次插线时分配），用来区分"线插在哪一把吉他上"。 */
    public static java.util.UUID idOf(ItemStack stack) {
        return stack.getItem() instanceof GuitarItem ? stack.get(ModRegistry.GUITAR_ID.get()) : null;
    }

    public static java.util.UUID ensureId(ItemStack stack) {
        java.util.UUID id = stack.get(ModRegistry.GUITAR_ID.get());
        if (id == null) {
            id = java.util.UUID.randomUUID();
            stack.set(ModRegistry.GUITAR_ID.get(), id);
        }
        return id;
    }

    /** 物品栏里右键：光标拿背带 → 装上/交换；光标为空且吉他有背带 → 取下。 */
    @Override
    public boolean overrideOtherStackedOnMe(ItemStack stack, ItemStack other, net.minecraft.world.inventory.Slot slot,
                                            net.minecraft.world.inventory.ClickAction action, Player player, net.minecraft.world.entity.SlotAccess access) {
        if (action != net.minecraft.world.inventory.ClickAction.SECONDARY || !slot.allowModification(player) || isLegacy()) return false;
        if (other.getItem() instanceof StringsItem) {          // 拿着琴弦右键吉他：换上新弦（没磨完也可以换）
            StringsItem.restring(stack);
            if (!player.getAbilities().instabuild) other.shrink(1);
            player.playSound(net.minecraft.sounds.SoundEvents.CHAIN_PLACE, 0.7f, 1.6f);
            return true;
        }
        if (!other.isEmpty() && !(other.getItem() instanceof StrapItem)) return false;
        var current = stack.get(ModRegistry.STRAP.get());
        var cursor = other.getItem() instanceof StrapItem s ? s.color() : null;
        var r = StrapSwap.swap(current, cursor, other.getCount());
        if (!r.changed()) return false;
        if (r.newGuitarStrap() == null) stack.remove(ModRegistry.STRAP.get());
        else stack.set(ModRegistry.STRAP.get(), r.newGuitarStrap());
        if (cursor != null) other.shrink(1);
        if (r.toCursor() != null) access.set(new ItemStack(ModRegistry.STRAPS.get(r.toCursor()).get()));
        if (r.toInventory() != null) {
            ItemStack old = new ItemStack(ModRegistry.STRAPS.get(r.toInventory()).get());
            if (!player.getInventory().add(old)) player.drop(old, false);
        }
        player.playSound(cursor != null ? net.minecraft.sounds.SoundEvents.BUNDLE_INSERT : net.minecraft.sounds.SoundEvents.BUNDLE_REMOVE_ONE,
                0.8f, 0.8f + player.level().getRandom().nextFloat() * 0.4f);
        return true;
    }

    /** 木吉他琴体厚，演奏姿势是右手手肘架在琴体上。 */
    public boolean isAcoustic() { return acoustic; }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide) {
            // 演奏由拨片发起：左手拿吉他，右手拿拨片右键
            player.displayClientMessage(Component.translatable("message.riffcraft.hold_hint"), true);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        if (entry == null) {
            tooltip.add(Component.translatable(getDescriptionId() + ".desc").withStyle(ChatFormatting.GOLD));
            tooltip.add(Component.translatable("tooltip.riffcraft.legacy").withStyle(ChatFormatting.DARK_GRAY));
        } else {
            boolean shift = dev.riffcraft.platform.Platform.get().isClient() && ShiftKey.down();
            for (var line : dev.riffcraft.catalog.SpecLines.lines(entry.modelId(), entry.specFields(), shift)) {
                tooltip.add(Component.translatable(line.key()).withStyle(switch (line.style()) {
                    case GOLD -> ChatFormatting.GOLD;
                    case GRAY -> ChatFormatting.GRAY;
                    case DARK_GRAY -> ChatFormatting.DARK_GRAY;
                }));
            }
        }
        if (!isLegacy()) {
            Integer life = stack.get(ModRegistry.STRINGS.get());
            tooltip.add((life == null ? Component.translatable("tooltip.riffcraft.unstrung")
                    : Component.translatable("tooltip.riffcraft.strings", StringRules.percent(life)))
                    .withStyle(life == null ? ChatFormatting.RED : ChatFormatting.GRAY));
        }
        var strap = stack.get(ModRegistry.STRAP.get());
        if (strap != null) tooltip.add(Component.translatable("tooltip.riffcraft.strap",
                Component.translatable("color.minecraft." + strap.getName())).withStyle(ChatFormatting.GRAY));
        BlockPos pair = stack.get(ModRegistry.WIRELESS_PAIR.get());
        tooltip.add((pair == null ? Component.translatable("tooltip.riffcraft.wireless_none")
                : Component.translatable("tooltip.riffcraft.wireless", pair.toShortString())).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.riffcraft.guitar_hint").withStyle(ChatFormatting.DARK_GRAY));
    }

    /** 只在客户端调用 Screen（悬停文字只在客户端生成）。 */
    private static final class ShiftKey {
        static boolean down() { return net.minecraft.client.gui.screens.Screen.hasShiftDown(); }
    }
}
