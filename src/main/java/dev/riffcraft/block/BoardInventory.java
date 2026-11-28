package dev.riffcraft.block;

import dev.riffcraft.item.PedalItem;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;

/**
 * 效果器板的库存：每格最多 1 个效果器。存档沿用旧 ItemStackHandler 的 NBT 形状
 * （{Items:[{Slot, id, count, ...}], Size}），所以旧存档照常读取。
 */
public class BoardInventory extends SimpleContainer {
    private final Runnable onChanged;
    private boolean loading;

    /** onChanged：内容变化时调用（方块实体用来标脏并同步给客户端）。 */
    public BoardInventory(int size, Runnable onChanged) {
        super(size);
        this.onChanged = onChanged;
    }

    @Override
    public int getMaxStackSize() { return 1; }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) { return stack.getItem() instanceof PedalItem; }

    @Override
    public void setChanged() {
        super.setChanged();
        if (!loading) onChanged.run();
    }

    public CompoundTag save(HolderLookup.Provider registries) {
        ListTag items = new ListTag();
        for (int i = 0; i < getContainerSize(); i++) {
            ItemStack stack = getItem(i);
            if (stack.isEmpty()) continue;
            CompoundTag entry = new CompoundTag();
            entry.putInt("Slot", i);
            items.add(stack.save(registries, entry));
        }
        CompoundTag tag = new CompoundTag();
        tag.put("Items", items);
        tag.putInt("Size", getContainerSize());
        return tag;
    }

    /** 读档：不触发变化回调；超出本板槽位数的条目忽略；Slot 不论存成 byte 还是 int 都能读。 */
    public void load(HolderLookup.Provider registries, CompoundTag tag) {
        loading = true;
        try {
            clearContent();
            ListTag items = tag.getList("Items", Tag.TAG_COMPOUND);
            for (int i = 0; i < items.size(); i++) {
                CompoundTag entry = items.getCompound(i);
                int slot = entry.getInt("Slot");
                if (slot < 0 || slot >= getContainerSize()) continue;
                ItemStack.parse(registries, entry).ifPresent(stack -> setItem(slot, stack));
            }
        } finally {
            loading = false;
        }
    }
}
