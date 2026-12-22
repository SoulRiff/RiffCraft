package dev.riffcraft.block;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import dev.riffcraft.block.multi.Cells;
import dev.riffcraft.block.multi.MultiblockRules;
import dev.riffcraft.block.multi.MultiblockShape;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * 录音台的方块实体：只存歌的 UUID，歌本身由 {@link SongService} 管（存在世界目录下）。
 * 服务器上加入世界（区块载入）时向服务登记；区块卸载时只从服务里拿掉（不转孤立）；
 * 真正拆掉由 {@link RecordingDeskBlock#onRemove} 转孤立。
 * 只在主格（cell 0）上。NBT 的 layout 标记格局版本（{@link DeviceLayout}）：缺省 / 小于 2 的是设备改版前的 2×2 老存档，
 * 载入后迁移一次：清掉老格子（不掉落）、补偿 2 个监听音箱，歌和 UUID 不动。
 */
public class RecordingDeskBlockEntity extends BlockEntity {
    private static final String TAG_SONG = "song";
    private static final String TAG_OWED = "owed";
    private static final String TAG_SPK_L = "spkL";                 // 配对的左 / 右监听音箱（BlockPos.asLong）
    private static final String TAG_SPK_R = "spkR";
    private static final String TAG_MULTI = "multi";                // 改版前 J3 老存档的标记：1 = 2×2 整套（带两只音箱）

    private UUID songId;
    /** 当前是否已在服务里登记（区块卸载后再载入要重新登记）。 */
    private boolean registered;
    /** 还欠的监听音箱数（NBT owed）：老存档读出来就定了，不看清到几格；付清（服务端迁移任务）才归零。 */
    private int owed;
    /** 格局版本；新建的是当前版本，读到老存档（没有 layout）时由 loadAdditional 改成 0。 */
    private int layout = DeviceLayout.CURRENT;
    /** 配对的监听音箱（服务端由 {@link RecordingDeskBlock#repair} 算，存档并随更新标签同步给客户端）。 */
    private SpeakerPairing.Pair speakers = SpeakerPairing.Pair.EMPTY;

    public RecordingDeskBlockEntity(BlockPos pos, BlockState state) {
        this(ModRegistry.RECORDING_DESK_BE.get(), pos, state);
    }

    /** 测试用：方块实体类型由测试自己造（注册表在测试里已冻结）。 */
    RecordingDeskBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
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

    /** 当前配对的左右监听音箱（客户端读的也是这个，来自更新标签）。 */
    public SpeakerPairing.Pair speakers() { return speakers; }

    /** 改配对；有变化时存盘并通知客户端，返回是否有变化。 */
    boolean setSpeakers(SpeakerPairing.Pair p) {
        if (p.equals(speakers)) return false;
        speakers = p;
        setChanged();
        if (level != null && !level.isClientSide) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        return true;
    }

    /** 格局版本（老存档为 0）。 */
    int layout() { return layout; }

    /**
     * 老存档迁移（纯逻辑 + 一个清格子的出口，测试直接调）：layout 已是当前版本 → 什么都不做返回 0；
     * 否则清掉老录音台多出来的三格（只清确实是本套的老格子），老格子都已加载时记成当前版本。返回清掉的格数。
     * 歌（UUID）、DeskKey（主格坐标）都不动。
     */
    int migrateLayout(Cells w, Direction f, Consumer<BlockPos> clear) {
        if (layout >= DeviceLayout.CURRENT) return 0;
        int n = MultiblockRules.trimLegacy(w, MultiblockShape.LEGACY_DESK, MultiblockShape.DESK, worldPosition, f, clear);
        if (MultiblockRules.staleCellsLoaded(w, MultiblockShape.LEGACY_DESK, MultiblockShape.DESK, worldPosition, f)) {
            layout = DeviceLayout.CURRENT;
            setChanged();
        }
        return n;
    }

    /** 还欠玩家几个监听音箱（读老存档时定：J3 的 2×2 录音台带两只音箱 = 欠 2，J2 单格的欠 0）；付清前随存档保存。 */
    int owed() { return owed; }

    /** 付清欠的音箱：返回要掉几个，并清零（之后再调返回 0）。和清掉了几格、老格子的区块加载没加载都无关。 */
    int payOwed() {
        int n = owed;
        if (n > 0) {
            owed = 0;
            setChanged();
        }
        return n;
    }

    /** 服务端：真的清格子（setBlock 成空气，不掉落）并补偿监听音箱。 */
    private void runLayoutMigration(ServerLevel sl) {
        BlockState s = getBlockState();
        if (!(s.getBlock() instanceof RecordingDeskBlock b)) return;
        migrateLayout(b.cells(sl), s.getValue(RecordingDeskBlock.FACING),
                p -> sl.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
        int speakers = payOwed();
        if (speakers > 0) Block.popResource(sl, worldPosition, new ItemStack(ModRegistry.MONITOR_SPEAKER_ITEM.get(), speakers));
    }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        // 区块载入时（读完 NBT 之后）在主线程调用；新放置的录音台此时还没有歌，由 setPlacedBy 建
        SongService songs = SongService.get();
        if (level instanceof ServerLevel && songId != null && !registered && songs != null) register(songs);
        if (level instanceof ServerLevel sl && layout < DeviceLayout.CURRENT) DeviceLayout.schedule(sl, this, () -> runLayoutMigration(sl));
        // 区块载入后重新核对配对（音箱可能在没加载的时候被拆 / 放过）：不在载入过程里算，排到下一次处理任务
        if (level instanceof ServerLevel sl && getBlockState().getBlock() instanceof RecordingDeskBlock b && b.cell(getBlockState()) == 0) {
            DeviceLayout.schedule(sl, this, () -> RecordingDeskBlock.repairAround(sl, worldPosition, SpeakerPairing.RANGE * 2, java.util.List.of()));
        }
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
        tag.putInt(DeviceLayout.TAG, layout);
        if (owed > 0) tag.putInt(TAG_OWED, owed);
        putSpeakers(tag);
    }

    private void putSpeakers(CompoundTag tag) {
        if (speakers.left() != null) tag.putLong(TAG_SPK_L, speakers.left().asLong());
        if (speakers.right() != null) tag.putLong(TAG_SPK_R, speakers.right().asLong());
    }

    /** 客户端只需要配对（Task 4 按它决定出声位置）：更新标签只带这两个键，歌 id 之类不外发。 */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        putSpeakers(tag);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        songId = tag.hasUUID(TAG_SONG) ? tag.getUUID(TAG_SONG) : null;
        speakers = new SpeakerPairing.Pair(tag.contains(TAG_SPK_L) ? BlockPos.of(tag.getLong(TAG_SPK_L)) : null,
                tag.contains(TAG_SPK_R) ? BlockPos.of(tag.getLong(TAG_SPK_R)) : null);
        layout = tag.contains(DeviceLayout.TAG) ? tag.getInt(DeviceLayout.TAG) : 0;
        // 有 layout = 改版后存过，欠的数以存的为准；没有 = 改版前的老存档，按 multi 标记定
        owed = tag.contains(DeviceLayout.TAG) ? tag.getInt(TAG_OWED) : tag.getByte(TAG_MULTI) == 1 ? DeviceLayout.DESK_SPEAKERS : 0;
    }
}
