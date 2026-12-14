package dev.riffcraft.block;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;

/**
 * 录音台的方块实体：只存歌的 UUID，歌本身由 {@link SongService} 管（存在世界目录下）。
 * 服务器上加入世界（区块载入）时向服务登记；区块卸载时只从服务里拿掉（不转孤立）；
 * 真正拆掉由 {@link RecordingDeskBlock#onRemove} 转孤立。
 * 只在整套的主格（cell 0）上。NBT 的 multi 标记：1 = 已是 2×2 整套（J3 起新放的一开始就是）；
 * 没有标记的是 J2 的单格旧录音台，载入后让主格检查一次，补上其余三格（见 {@link RecordingDeskBlock#legacyCheck}）。
 */
public class RecordingDeskBlockEntity extends BlockEntity implements RecordingDeskBlock.LegacyState {
    private static final String TAG_SONG = "song";
    private static final String TAG_MULTI = "multi";

    private UUID songId;
    /** 当前是否已在服务里登记（区块卸载后再载入要重新登记）。 */
    private boolean registered;
    /** 已是 2×2 整套（NBT multi = 1）。/setblock 放出来的主格也没有标记，同样会补上其余三格。 */
    private boolean multi;
    /** 这次载入里是否已经打过"长不成整套"的日志（每次载入只打一次）。 */
    private boolean loneNoticed;

    public RecordingDeskBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.RECORDING_DESK_BE.get(), pos, state);
    }

    /** 这台录音台的歌；还没有歌时为 null。 */
    public UUID songId() { return songId; }

    /** 放置时刚建好的歌（已在服务里登记）。 */
    void setSong(UUID id) {
        songId = id;
        registered = id != null;
        setChanged();
    }

    /**
     * 没有歌（例如用指令放出来的，或原来的歌确实丢了）就新建一首，leader 当队长。
     * 有歌 UUID 但还没登记上（服务晚就绪 / 上次读盘出错）就先重试登记；读盘还是出错就保持原样，绝不另建新歌。
     */
    void ensureSong(UUID leader) {
        if (songId != null && registered) return;
        SongService songs = SongService.get();
        if (songs == null || !(level instanceof ServerLevel)) return;
        if (songId != null) register(songs);
        if (songId == null) setSong(RecordingDeskBlock.placed(songs, key(), leader));
    }

    private DeskKey key() { return DeskKey.of(level, worldPosition); }

    /** 已是 2×2 整套。 */
    @Override
    public boolean multi() { return multi; }

    /** 放置时、或旧录音台补完其余三格后调用。 */
    @Override
    public void markMulti() {
        if (multi) return;
        multi = true;
        setChanged();
    }

    /** 第一次返回 true（之后同一次载入里都是 false），用来只打一次日志。 */
    @Override
    public boolean firstLoneNotice() {
        if (loneNoticed) return false;
        loneNoticed = true;
        return true;
    }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        // 区块载入时（读完 NBT 之后）在主线程调用；新放置的录音台此时还没有歌，由 setPlacedBy 建
        SongService songs = SongService.get();
        if (level instanceof ServerLevel && songId != null && !registered && songs != null) register(songs);
        if (level instanceof ServerLevel sl && !multi) scheduleLegacyCheck(sl);
    }

    /**
     * 旧录音台：让主格检查一次（MultiblockBlock.tick → 补格或保持只有主格）。
     * 区块载入时 setLevel 比区块的 tick 容器登记得早，这时直接 scheduleTick 会被原版丢掉（"not loaded position"），
     * 所以排到服务器任务队列里，下一次处理任务时再排 tick；新放置的录音台到那时已由 setPlacedBy 标成整套，不排。
     */
    private void scheduleLegacyCheck(ServerLevel sl) {
        sl.getServer().tell(new TickTask(sl.getServer().getTickCount(), () -> {
            if (multi || isRemoved() || level != sl || !sl.isLoaded(worldPosition)) return;
            BlockState s = sl.getBlockState(worldPosition);
            if (s.getBlock() instanceof RecordingDeskBlock) sl.scheduleTick(worldPosition, s.getBlock(), 1);
        }));
    }

    private void register(SongService songs) {
        SongService.Registration r = songs.register(key(), songId, SongService.nowMs());
        registered = r.ok();
        if (r.dropsSong()) {
            // 歌文件确实不在了，或这首歌已挂在另一台录音台上（例如 /clone 复制了方块实体）：放弃这个引用
            RiffCraft.LOG.warn("Recording desk at {} cannot use song {} ({}); a new song will be created on next use",
                    worldPosition, songId, r);
            songId = null;
            setChanged();
        } else if (r == SongService.Registration.RETRY) {
            // 读盘 / 解析出错但文件还在：留着 UUID，下次使用（ensureSong）或下次区块载入时再试
            RiffCraft.LOG.warn("Recording desk at {} could not load song {} yet; will retry", worldPosition, songId);
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        // 区块卸载和拆掉都会走到这里；拆掉时 onRemove 已经转孤立，这里不会再找到它
        SongService songs = SongService.get();
        if (registered && songs != null && level instanceof ServerLevel) songs.unregister(key(), songId);
        registered = false;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (songId != null) tag.putUUID(TAG_SONG, songId);
        if (multi) tag.putByte(TAG_MULTI, (byte) 1);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        songId = tag.hasUUID(TAG_SONG) ? tag.getUUID(TAG_SONG) : null;
        multi = tag.getByte(TAG_MULTI) == 1;
    }
}
