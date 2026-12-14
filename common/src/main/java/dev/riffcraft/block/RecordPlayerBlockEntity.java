package dev.riffcraft.block;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.disc.MasterDisc;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService.Registration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 唱机的方块实体（只在主格 = Hi-Fi 柜）：存唱片槽里的那张唱片（整个物品，音频不在里面，只有快照 UUID）和"在放"。
 * 唱片随更新包同步到客户端，方块实体渲染器才能把它画在唱盘上（{@link #disc()} 客户端也有）。
 * <ul>
 *   <li>区块载入（{@link #setLevel}，读完 NBT 之后）：有唱片就安静地重新登记（{@link RecordPlayerBlock#loaded}），
 *       按存下来的"在放"决定放不放，不发 SONG_PLAYBACK；</li>
 *   <li>区块卸载（{@link #setRemoved}）：只从服务里拿掉，唱片留在槽里；</li>
 *   <li>"在放"由服务器的换灯出口写（{@link #playingChanged}）：放入、取出、红石都经过它。</li>
 * </ul>
 */
public class RecordPlayerBlockEntity extends BlockEntity {
    private static final String TAG_DISC = "disc";
    private static final String TAG_PLAYING = "playing";

    private ItemStack disc = ItemStack.EMPTY;
    private boolean playing;
    /** 当前已在服务里登记（区块卸载后再载入要重新登记）。 */
    private boolean registered;

    public RecordPlayerBlockEntity(BlockPos pos, BlockState state) {
        this(ModRegistry.RECORD_PLAYER_BE.get(), pos, state);
    }

    /** 测试用：方块实体类型由测试自己造（注册表在测试里已冻结）。 */
    RecordPlayerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    /** 唱片槽里的唱片（空槽为 EMPTY）。客户端也有（随更新包同步）。 */
    public ItemStack disc() { return disc; }

    /** 存下来的"在放"（区块重载后按它决定放不放）。 */
    public boolean playing() { return playing; }

    /** 放入唱片（服务器端，登记成功之后）。 */
    void setDisc(ItemStack stack) {
        disc = stack;
        registered = !stack.isEmpty();
        changed();
    }

    /** 取出唱片：返回它并清空槽；空槽返回 EMPTY（只会给出一次）。 */
    ItemStack takeDisc() {
        ItemStack out = disc;
        if (out.isEmpty()) return ItemStack.EMPTY;
        disc = ItemStack.EMPTY;
        registered = false;
        playing = false;
        changed();
        return out;
    }

    /** 服务器换灯时调用（{@link SongService} 的换灯出口）：记下"在放"，存档用。 */
    public void playingChanged(boolean now) {
        if (playing == now) return;
        playing = now;
        setChanged();
    }

    private void changed() {
        setChanged();
        if (level != null && !level.isClientSide) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    private DeskKey key() { return DeskKey.of(level, worldPosition); }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        // 区块载入时（读完 NBT 之后）在主线程调用（common 里没有 onLoad，用 J2 录音台同一个钩子）；新放置的唱机此时槽是空的
        if (level instanceof ServerLevel && !disc.isEmpty() && !registered) {
            MasterDisc data = disc.get(ModRegistry.MASTER_DISC_DATA.get());
            Registration r = RecordPlayerBlock.loaded(SongService.get(), key(), data, getBlockState().getValue(RecordPlayerBlock.FACING),
                    playing, SongService.nowMs());
            registered = r.ok();
            if (!registered) {
                // 唱片留在槽里（是玩家的物品），空手右键仍能取出；快照找不到时不会出声
                RiffCraft.LOG.warn("Record player at {} cannot play its disc ({}); eject and re-insert it", worldPosition, r);
            }
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        // 区块卸载和拆掉都会走到这里；拆掉时 onRemove 已经取出，这里不会再找到它
        SongService songs = SongService.get();
        MasterDisc data = disc.isEmpty() ? null : disc.get(ModRegistry.MASTER_DISC_DATA.get());
        if (registered && songs != null && data != null && level instanceof ServerLevel) songs.unregister(key(), data.discId());
        registered = false;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (!disc.isEmpty()) tag.put(TAG_DISC, disc.save(registries));
        if (playing) tag.putBoolean(TAG_PLAYING, true);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        disc = tag.contains(TAG_DISC) ? ItemStack.parseOptional(registries, tag.getCompound(TAG_DISC)) : ItemStack.EMPTY;
        playing = tag.getBoolean(TAG_PLAYING);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) { return saveCustomOnly(registries); }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
