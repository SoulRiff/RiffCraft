package dev.riffcraft.block;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.item.PedalItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.ItemStackHandler;

public class PedalboardBlockEntity extends BlockEntity implements dev.riffcraft.api.PedalHost {
    /** 被创造模式玩家拆掉（只在这一刻有用，不存档）。 */
    public transient boolean creativeBreak;

    private final ItemStackHandler inventory;

    public PedalboardBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.PEDALBOARD_BE.get(), pos, state);
        int slots = state.getBlock() instanceof PedalboardBlock b ? b.size().slotCount() : 3;
        this.inventory = new ItemStackHandler(slots) {
            @Override
            public boolean isItemValid(int slot, ItemStack stack) {
                return stack.getItem() instanceof PedalItem;
            }

            @Override
            public int getSlotLimit(int slot) { return 1; }

            @Override
            protected void onContentsChanged(int slot) {
                setChanged();
                if (level != null && !level.isClientSide) {
                    level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
                }
            }
        };
    }

    public ItemStackHandler inventory() { return inventory; }

    @Override
    public java.util.List<net.minecraft.world.item.ItemStack> chainPedals() {
        java.util.List<net.minecraft.world.item.ItemStack> out = new java.util.ArrayList<>();
        for (int i = 0; i < inventory.getSlots(); i++) out.add(inventory.getStackInSlot(i));
        return out;
    }

    /** 切换某个槽位效果器的开关（空手右键踩开关和踩钉共用）。只在服务端调用。返回是否切换了。 */
    public boolean toggleSlot(int slot) {
        if (level == null || level.isClientSide || slot < 0 || slot >= inventory.getSlots()) return false;
        ItemStack pedal = inventory.getStackInSlot(slot);
        if (!(pedal.getItem() instanceof PedalItem)) return false;
        pedal = pedal.copy();
        dev.riffcraft.item.PedalSettings s = PedalItem.settings(pedal);
        pedal.set(ModRegistry.PEDAL_SETTINGS.get(), s.withOn(!s.on()));
        inventory.setStackInSlot(slot, pedal);
        level.playSound(null, worldPosition, net.minecraft.sounds.SoundEvents.STONE_BUTTON_CLICK_ON,
                net.minecraft.sounds.SoundSource.BLOCKS, 0.6f, s.on() ? 0.8f : 1.1f);
        return true;
    }

    /** 调某个槽位效果器的旋钮（index < 0 = 切开关）。只在服务端调用。 */
    public void setSlotKnob(int slot, int index, float value) {
        if (level == null || level.isClientSide || slot < 0 || slot >= inventory.getSlots()) return;
        if (index < 0) { toggleSlot(slot); return; }
        ItemStack pedal = inventory.getStackInSlot(slot);
        if (!(pedal.getItem() instanceof PedalItem p)) return;
        pedal = pedal.copy();
        pedal.set(ModRegistry.PEDAL_SETTINGS.get(), PedalItem.settings(pedal).withKnob(index, value, p.type()));
        inventory.setStackInSlot(slot, pedal);
    }

    public int firstEmptySlot() {
        for (int i = 0; i < inventory.getSlots(); i++) if (inventory.getStackInSlot(i).isEmpty()) return i;
        return -1;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("pedals", inventory.serializeNBT(registries));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("pedals")) inventory.deserializeNBT(registries, tag.getCompound("pedals"));
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
