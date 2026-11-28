package dev.riffcraft.block;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BoardInventoryCodecTest {
    private static final net.minecraft.core.HolderLookup.Provider REG = RegistryAccess.EMPTY;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** 旧 ItemStackHandler.serializeNBT 的形状：{Items:[{Slot, id, count, ...}], Size}。 */
    private static CompoundTag oldShape(boolean slotAsByte) {
        CompoundTag a = new CompoundTag();
        if (slotAsByte) a.putByte("Slot", (byte) 2); else a.putInt("Slot", 2);
        a.putString("id", "minecraft:stick");
        a.putInt("count", 1);
        CompoundTag b = new CompoundTag();
        if (slotAsByte) b.putByte("Slot", (byte) 0); else b.putInt("Slot", 0);
        b.putString("id", "minecraft:apple");
        b.putInt("count", 1);
        ListTag items = new ListTag();
        items.add(a);
        items.add(b);
        CompoundTag root = new CompoundTag();
        root.put("Items", items);
        root.putInt("Size", 4);
        return root;
    }

    @Test
    void loadsOldHandlerFormatIntoTheSameSlots() {
        for (boolean asByte : new boolean[]{false, true}) {
            BoardInventory inv = new BoardInventory(4, () -> {});
            inv.load(REG, oldShape(asByte));
            assertEquals(4, inv.getContainerSize());
            assertTrue(inv.getItem(0).is(Items.APPLE));
            assertTrue(inv.getItem(1).isEmpty());
            assertTrue(inv.getItem(2).is(Items.STICK));
            assertTrue(inv.getItem(3).isEmpty());
        }
    }

    @Test
    void saveKeepsTheOldShapeAndRoundTrips() {
        BoardInventory inv = new BoardInventory(3, () -> {});
        inv.setItem(1, new ItemStack(Items.STICK));
        CompoundTag tag = inv.save(REG);

        assertEquals(3, tag.getInt("Size"));
        ListTag items = tag.getList("Items", 10);
        assertEquals(1, items.size());
        assertEquals(1, items.getCompound(0).getInt("Slot"));
        assertEquals("minecraft:stick", items.getCompound(0).getString("id"));

        BoardInventory back = new BoardInventory(3, () -> {});
        back.load(REG, tag);
        assertTrue(back.getItem(0).isEmpty());
        assertTrue(back.getItem(1).is(Items.STICK));
        assertTrue(back.getItem(2).isEmpty());
    }

    @Test
    void ignoresSlotsBeyondTheBoardAndStaysSilentWhileLoading() {
        int[] changes = {0};
        BoardInventory inv = new BoardInventory(2, () -> changes[0]++);
        inv.load(REG, oldShape(false));          // 槽位 2 超出 2 格：忽略
        assertTrue(inv.getItem(0).is(Items.APPLE));
        assertEquals(0, changes[0], "loading must not fire change callbacks");
        inv.setItem(1, new ItemStack(Items.STICK));
        assertEquals(1, changes[0]);
        inv.setChanged();
        assertEquals(2, changes[0]);
    }

    @Test
    void oneItemPerSlot() {
        BoardInventory inv = new BoardInventory(1, () -> {});
        inv.setItem(0, new ItemStack(Items.STICK, 5));
        assertEquals(1, inv.getItem(0).getCount());
        assertEquals(1, inv.getMaxStackSize());
    }
}
