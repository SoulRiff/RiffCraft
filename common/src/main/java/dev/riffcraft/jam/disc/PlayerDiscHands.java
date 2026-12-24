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
        give(player, stack);
    }

    /** 把一个不可堆叠的物品（例如从唱机取出的唱片）放进玩家背包的空格子，没有空格子就掉在脚下（见 {@link #giveOrDrop}）。 */
    public static void give(ServerPlayer player, ItemStack stack) {
        Inventory inv = player.getInventory();
        giveOrDrop(new Pocket() {
            @Override public int freeSlot() { return inv.getFreeSlot(); }

            @Override public void put(int slot, ItemStack s) {
                inv.setItem(slot, s);
                inv.setChanged();
            }

            @Override public void drop(ItemStack s) { player.drop(s, false); }
        }, stack);
    }

    /** 给物品时用到的背包操作（测试里换成假的）。 */
    interface Pocket {
        /** 主背包里的空格子，没有为 -1。 */
        int freeSlot();

        void put(int slot, ItemStack s);

        /** 掉在玩家脚下。 */
        void drop(ItemStack s);
    }

    /**
     * 有空格子就放进去，没有就掉在脚下，任何游戏模式都一样。不用原版 {@code Inventory.add}：
     * 创造模式下背包满时它会把物品数量清零并返回 true，唱片就凭空没了。母带唱片不可堆叠，所以只看空格子。
     */
    static void giveOrDrop(Pocket p, ItemStack s) {
        int slot = p.freeSlot();
        if (slot >= 0) p.put(slot, s);
        else p.drop(s);
    }

    @Override public MasterDisc heldMaster() {
        ItemStack s = player.getMainHandItem();
        return s.is(ModRegistry.MASTER_DISC.get()) ? s.get(ModRegistry.MASTER_DISC_DATA.get()) : null;
    }

    @Override public boolean holdingMasterItem() { return player.getMainHandItem().is(ModRegistry.MASTER_DISC.get()); }

    @Override public boolean replaceHeldMaster(MasterDisc d) {
        ItemStack s = player.getMainHandItem();
        if (!s.is(ModRegistry.MASTER_DISC.get()) || s.get(ModRegistry.MASTER_DISC_DATA.get()) == null) return false;
        s.set(ModRegistry.MASTER_DISC_DATA.get(), d);
        return true;
    }

    @Override public boolean creative() { return player.hasInfiniteMaterials(); }

    @Override public void tell(String key, Object... args) {
        player.displayClientMessage(Component.translatable(key, args), true);
    }
}
