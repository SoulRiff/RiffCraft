package dev.riffcraft.menu;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.block.PedalboardBlockEntity;
import dev.riffcraft.item.PedalItem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.SlotItemHandler;

public class PedalboardMenu extends AbstractContainerMenu {
    public static final int SLOT_Y = 34;
    private final BlockPos pos;
    private final int boardSlots;

    public PedalboardMenu(int id, Inventory inv, BlockPos pos) {
        this(id, inv, pos, 3);
    }

    /** slotsHint：服务器告诉客户端的槽位数（客户端还没加载到方块实体时用它建占位格子，不会错位）。 */
    public PedalboardMenu(int id, Inventory inv, BlockPos pos, int slotsHint) {
        super(ModRegistry.PEDALBOARD_MENU.get(), id);
        this.pos = pos;
        IItemHandler handler = inv.player.level().getBlockEntity(pos) instanceof PedalboardBlockEntity be
                ? be.inventory() : new ItemStackHandler(Math.max(1, Math.min(18, slotsHint)));
        this.boardSlots = handler.getSlots();
        for (int i = 0; i < boardSlots; i++) {
            int[] xy = slotXY(boardSlots, i);
            addSlot(new SlotItemHandler(handler, i, xy[0], xy[1]) {
                @Override
                public boolean mayPlace(ItemStack stack) { return stack.getItem() instanceof PedalItem; }
            });
        }
        for (int row = 0; row < 3; row++)
            for (int col = 0; col < 9; col++)
                addSlot(new Slot(inv, col + row * 9 + 9, 8 + col * 18, 84 + row * 18));
        for (int col = 0; col < 9; col++) addSlot(new Slot(inv, col, 8 + col * 18, 142));
    }

    public BlockPos pos() { return pos; }

    /**
     * 槽位在界面中的位置：信号从右（输入）往左（输出），槽位 0 在最右；超过 6 个分两排（先下排、再上排，和板子上一致）。
     */
    public static int[] slotXY(int n, int i) {
        int rows = n > 6 ? 2 : 1;
        int perRow = (n + rows - 1) / rows;
        int step = Math.min(30, 156 / perRow);
        int row = i / perRow, col = i % perRow;
        int span = step * (perRow - 1);
        int right = 88 + span / 2 - 8;
        int y = rows == 1 ? SLOT_Y : (row == 0 ? SLOT_Y + 12 : SLOT_Y - 16);
        return new int[]{right - col * step, y};
    }

    public int boardSlots() { return boardSlots; }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index < boardSlots) {
            if (!moveItemStackTo(stack, boardSlots, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            if (!(stack.getItem() instanceof PedalItem) || !moveItemStackTo(stack, 0, boardSlots, false))
                return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY); else slot.setChanged();
        return copy;
    }

    @Override
    public boolean stillValid(Player player) {
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64.0
                && player.level().getBlockEntity(pos) instanceof PedalboardBlockEntity;
    }
}
