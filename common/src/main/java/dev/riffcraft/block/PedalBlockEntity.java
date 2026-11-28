package dev.riffcraft.block;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.item.PedalItem;
import dev.riffcraft.item.PedalSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** 放在地上的效果器：保存这一台效果器（类型 + 旋钮 + 开关）。 */
public class PedalBlockEntity extends BlockEntity implements dev.riffcraft.api.PedalHost {
    private ItemStack pedal = ItemStack.EMPTY;

    public PedalBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.PEDAL_BE.get(), pos, state);
    }

    public ItemStack pedal() { return pedal; }

    @Override
    public java.util.List<ItemStack> chainPedals() { return java.util.List.of(pedal); }

    public void setPedal(ItemStack stack) {
        pedal = stack.copyWithCount(1);
        sync();
    }

    /** 切换开关（空手右键和踩钉共用）。只在服务端调用。 */
    public boolean toggle() {
        if (level == null || level.isClientSide || !(pedal.getItem() instanceof PedalItem)) return false;
        PedalSettings s = PedalItem.settings(pedal);
        pedal.set(ModRegistry.PEDAL_SETTINGS.get(), s.withOn(!s.on()));
        level.playSound(null, worldPosition, SoundEvents.STONE_BUTTON_CLICK_ON, SoundSource.BLOCKS, 0.6f, s.on() ? 0.8f : 1.1f);
        sync();
        return true;
    }

    /** 调旋钮。只在服务端调用。 */
    public void setKnob(int index, float value) {
        if (!(pedal.getItem() instanceof PedalItem p)) return;
        pedal.set(ModRegistry.PEDAL_SETTINGS.get(), PedalItem.settings(pedal).withKnob(index, value, p.type()));
        sync();
    }

    private void sync() {
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.saveAdditional(tag, reg);
        if (!pedal.isEmpty()) tag.put("pedal", pedal.save(reg));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.loadAdditional(tag, reg);
        pedal = tag.contains("pedal") ? ItemStack.parseOptional(reg, tag.getCompound("pedal")) : ItemStack.EMPTY;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider reg) { return saveWithoutMetadata(reg); }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
