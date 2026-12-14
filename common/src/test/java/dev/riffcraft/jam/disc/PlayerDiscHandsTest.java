package dev.riffcraft.jam.disc;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 给唱片的"放进背包或掉在脚下"：不经过原版 Inventory.add（创造模式下背包满时它会把物品清零并返回 true，唱片就凭空没了）。
 */
class PlayerDiscHandsTest {
    /** 假口袋：freeSlot 固定，记录放进去和掉出去的物品。 */
    static final class FakePocket implements PlayerDiscHands.Pocket {
        final int free;
        final List<ItemStack> put = new ArrayList<>(), dropped = new ArrayList<>();

        FakePocket(int free) { this.free = free; }

        @Override public int freeSlot() { return free; }

        @Override public void put(int slot, ItemStack s) {
            assertEquals(free, slot);
            put.add(s);
        }

        @Override public void drop(ItemStack s) { dropped.add(s); }
    }

    @Test
    void freeSlotTakesTheDisc() {
        FakePocket p = new FakePocket(7);
        ItemStack disc = new ItemStack(Items.MUSIC_DISC_13);
        PlayerDiscHands.giveOrDrop(p, disc);
        assertEquals(List.of(disc), p.put);
        assertTrue(p.dropped.isEmpty());
        assertEquals(1, disc.getCount());
    }

    @Test
    void fullInventoryDropsTheDiscIntact() {
        FakePocket p = new FakePocket(-1);
        ItemStack disc = new ItemStack(Items.MUSIC_DISC_13);
        PlayerDiscHands.giveOrDrop(p, disc);
        assertTrue(p.put.isEmpty());
        assertEquals(1, p.dropped.size());
        assertEquals(1, p.dropped.get(0).getCount(), "dropped, not destroyed");
    }
}
