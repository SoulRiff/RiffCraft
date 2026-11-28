package dev.riffcraft.block;

import dev.riffcraft.ModRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** 展示方块里放的一把吉他（三脚架、墙挂、展示柜下半格共用）。 */
public class GuitarDisplayBlockEntity extends BlockEntity {
    private ItemStack guitar = ItemStack.EMPTY;

    public GuitarDisplayBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.GUITAR_DISPLAY_BE.get(), pos, state);
    }

    public ItemStack getGuitar() { return guitar; }

    public void setGuitar(ItemStack stack) {
        guitar = stack;
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.saveAdditional(tag, reg);
        // 始终写一个字段：取下吉他后同步给客户端的数据不能是空的（客户端会忽略空数据包，模型就留在架子上）
        tag.putBoolean("has_guitar", !guitar.isEmpty());
        if (!guitar.isEmpty()) tag.put("guitar", guitar.save(reg));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider reg) {
        super.loadAdditional(tag, reg);
        guitar = tag.contains("guitar") ? ItemStack.parseOptional(reg, tag.getCompound("guitar")) : ItemStack.EMPTY;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider reg) { return saveWithoutMetadata(reg); }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
