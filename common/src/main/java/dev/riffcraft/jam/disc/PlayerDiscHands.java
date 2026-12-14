package dev.riffcraft.jam.disc;

import dev.riffcraft.ModRegistry;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** {@link DiscHands} 在真服务器上的薄适配：直接操作 {@link ServerPlayer} 的背包。 */
public record PlayerDiscHands(ServerPlayer player) implements DiscHands {
    /** 玩家不在线时为 null。 */
    public static DiscHands of(ServerPlayer p) { return p == null ? null : new PlayerDiscHands(p); }

    private static boolean blank(ItemStack s) { return !s.isEmpty() && s.is(ModRegistry.BLANK_DISC.get()); }

    @Override public int blankCount() {
        Inventory inv = player.getInventory();
        int n = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (blank(s)) n += s.getCount();
        }
        return n;
    }

    @Override public boolean consumeBlank() {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (blank(s)) {
                s.shrink(1);
                inv.setChanged();
                return true;
            }
        }
        return false;
    }

    @Override public void giveMaster(MasterDisc d) {
        ItemStack stack = new ItemStack(ModRegistry.MASTER_DISC.get());
        stack.set(ModRegistry.MASTER_DISC_DATA.get(), d);
        // 背包放不下的部分掉在脚下（add 会把放进去的部分从 stack 里扣掉）
        if (!player.getInventory().add(stack) && !stack.isEmpty()) player.drop(stack, false);
    }

    @Override public MasterDisc heldMaster() {
        ItemStack s = player.getMainHandItem();
        return s.is(ModRegistry.MASTER_DISC.get()) ? s.get(ModRegistry.MASTER_DISC_DATA.get()) : null;
    }

    @Override public void tell(String key, Object... args) {
        player.displayClientMessage(Component.translatable(key, args), true);
    }
}
