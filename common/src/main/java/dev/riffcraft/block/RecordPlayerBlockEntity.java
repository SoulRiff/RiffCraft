package dev.riffcraft.block;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.disc.MasterDisc;
import dev.riffcraft.jam.disc.PlayerOverrides;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService.Registration;
import dev.riffcraft.block.multi.Cells;
import dev.riffcraft.block.multi.MultiblockRules;
import dev.riffcraft.block.multi.MultiblockShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/**
 * 唱机的方块实体（只在主格 = Hi-Fi 柜）：存唱片槽里的那张唱片（整个物品，音频不在里面，只有快照 UUID）和"在放"。
 * 唱片随更新包同步到客户端，方块实体渲染器才能把它画在唱盘上（{@link #disc()} 客户端也有）。
 * <ul>
 *   <li>区块载入（{@link #setLevel}，读完 NBT 之后）：有唱片就排一个任务，等区块载入完再安静地重新登记（{@link RecordPlayerBlock#loaded}），
 *       按存下来的"在放"决定放不放，不发 SONG_PLAYBACK；</li>
 *   <li>区块卸载（{@link #setRemoved}）：只从服务里拿掉，唱片留在槽里；</li>
 *   <li>"在放"由服务器的换灯出口写（{@link #playingChanged}）：放入、取出、红石都经过它。</li>
 * </ul>
 */
public class RecordPlayerBlockEntity extends BlockEntity {
    private static final String TAG_DISC = "disc";
    private static final String TAG_PLAYING = "playing";
    private static final String TAG_OVERRIDES = "overrides";

    private ItemStack disc = ItemStack.EMPTY;
    private boolean playing;
    /** 面板调过的投影站位覆盖（谁都能调）；换 / 取唱片时清空，随存档保存，同一张唱片留着就一直在。 */
    private PlayerOverrides overrides = new PlayerOverrides();
    /** 格局版本（{@link DeviceLayout}）；新建的是当前版本，读到老存档（没有 layout）时由 loadAdditional 改成 0。 */
    private int layout = DeviceLayout.CURRENT;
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

    /** 站位覆盖（只读视图用；改它走 {@link #overrides(PlayerOverrides)} 或换 / 取唱片）。 */
    public PlayerOverrides overrides() { return overrides; }

    /** 服务器的覆盖表有变化：整表换成新的并存档（{@link SongService#overridesSink}）。 */
    public void overrides(PlayerOverrides now) {
        overrides = now.copy();
        setChanged();
    }

    /** 放入唱片（服务器端，登记成功之后）。换了唱片，旧的站位覆盖作废。 */
    void setDisc(ItemStack stack) {
        overrides.clear();
        disc = stack;
        registered = !stack.isEmpty();
        changed();
    }

    /** 取出唱片：返回它并清空槽；空槽返回 EMPTY（只会给出一次）。 */
    ItemStack takeDisc() {
        ItemStack out = disc;
        if (out.isEmpty()) return ItemStack.EMPTY;
        disc = ItemStack.EMPTY;
        overrides.clear();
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

    /**
     * 区块载入后重新登记（{@link #registerLoaded} 调用；测试直接调用）。失败（快照不在 = ABSENT，服务没起来 / 读盘出错 = RETRY）
     * 不会再自动重试：清掉存下来的"在放"，否则灯亮着却没声音、重载后还照样亮。唱片留在槽里，取出再放入即可重试。
     */
    Registration reload(@Nullable SongService songs, DeskKey key, @Nullable MasterDisc data, Direction facing, long now) {
        Registration r = RecordPlayerBlock.loaded(songs, key, data, facing, playing, now, overrides);
        registered = r.ok();
        if (!registered && playing) {
            playing = false;
            setChanged();
        }
        return r;
    }

    // ───────────── 客户端的纯视觉状态（不存档、不同步） ─────────────

    /** 唱臂：上一次看到的"在放"和它变化的本机毫秒（第一次看到时当作早就是这样，不做过渡）。 */
    private boolean armPlaying;
    private boolean armSeen;
    private long armChangedMs;
    /** 唱盘停下时保持的角度（{@link dev.riffcraft.client.render.RecordPlayerRenderer} 每帧写）。 */
    private float platterDeg;

    /** 客户端渲染：记下"在放"的变化时刻，返回它（本机毫秒），给唱臂过渡用。 */
    public long armChangedAt(boolean playingNow, long nowClientMs) {
        if (!armSeen) {
            armSeen = true;
            armPlaying = playingNow;
            armChangedMs = Long.MIN_VALUE / 4;
        } else if (playingNow != armPlaying) {
            armPlaying = playingNow;
            armChangedMs = nowClientMs;
        }
        return armChangedMs;
    }

    public float platterDeg() { return platterDeg; }

    public void platterDeg(float deg) { platterDeg = deg; }

    /**
     * 熄灯任务的判断（{@link #scheduleLampOff}）：已经重新登记（例如取出又放入）、方块实体已移除、不是唱机主格、灯本来就灭时
     * 返回 null（不改）；否则返回灭灯的状态。
     */
    static @Nullable BlockState lampOffAfterFailedLoad(boolean registered, boolean removed, BlockState s) {
        if (registered || removed || !(s.getBlock() instanceof RecordPlayerBlock)) return null;
        if (s.getValue(RecordPlayerBlock.CELL) != 0 || !s.getValue(RecordPlayerBlock.PLAYING)) return null;
        return s.setValue(RecordPlayerBlock.PLAYING, false);
    }

    /** 格局版本（老存档为 0）。 */
    int layout() { return layout; }

    /**
     * 老存档迁移（测试直接调）：layout 已是当前版本 → 返回 0；否则清掉老唱机上面那格（Hi-Fi 柜时代的格 1），
     * 老格子已加载时记成当前版本。唱片、在放、站位覆盖都不动。返回清掉的格数。
     */
    int migrateLayout(Cells w, Direction f, Consumer<BlockPos> clear) {
        if (layout >= DeviceLayout.CURRENT) return 0;
        int n = MultiblockRules.trimLegacy(w, MultiblockShape.LEGACY_RECORD_PLAYER, MultiblockShape.RECORD_PLAYER, worldPosition, f, clear);
        if (MultiblockRules.staleCellsLoaded(w, MultiblockShape.LEGACY_RECORD_PLAYER, MultiblockShape.RECORD_PLAYER, worldPosition, f)) {
            layout = DeviceLayout.CURRENT;
            setChanged();
        }
        return n;
    }

    /** 服务端：真的清格子（setBlock 成空气，不掉落）。 */
    private void runLayoutMigration(ServerLevel sl) {
        BlockState s = getBlockState();
        if (!(s.getBlock() instanceof RecordPlayerBlock b)) return;
        migrateLayout(b.cells(sl), s.getValue(RecordPlayerBlock.FACING), p -> sl.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
    }

    /** 渲染包围盒（客户端 BER 每帧要，存着不再新建；方块实体的坐标不会变）。 */
    private AABB renderBox;

    /** 单格，和朝向无关。 */
    public static AABB renderBox(BlockPos main) {
        return new AABB(main);
    }

    public AABB renderBox() {
        AABB b = renderBox;
        if (b == null) renderBox = b = renderBox(worldPosition);
        return b;
    }

    private DeskKey key() { return DeskKey.of(level, worldPosition); }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        if (level instanceof ServerLevel sl && layout < DeviceLayout.CURRENT) DeviceLayout.schedule(sl, this, () -> runLayoutMigration(sl));
        // 区块载入时（读完 NBT 之后）在主线程调用（common 里没有 onLoad，用 J2 录音台同一个钩子）；新放置的唱机此时槽是空的。
        // 登记会换灯、setChanged，要读本区块和邻区块；这时区块还没载入完，读了主线程会永远等下去，所以排到之后的任务里
        if (level instanceof ServerLevel sl && !disc.isEmpty() && !registered) DeviceLayout.schedule(sl, this, () -> registerLoaded(sl));
    }

    /** 区块载入完之后（{@link #setLevel} 排的任务）登记槽里的唱片；等待期间已被取出，或取出又放入（已登记）就不动。 */
    private void registerLoaded(ServerLevel sl) {
        if (disc.isEmpty() || registered || !(getBlockState().getBlock() instanceof RecordPlayerBlock)) return;
        MasterDisc data = disc.get(ModRegistry.MASTER_DISC_DATA.get());
        Registration r = reload(SongService.get(), key(), data, getBlockState().getValue(RecordPlayerBlock.FACING), SongService.nowMs());
        if (!registered) {
            // 唱片留在槽里（是玩家的物品），空手右键仍能取出；快照找不到时不会出声，电源灯也要熄
            RiffCraft.LOG.warn("Record player at {} cannot play its disc ({}); eject and re-insert it", worldPosition, r);
            scheduleLampOff(sl);
        }
    }

    /**
     * 登记失败后熄掉存下来的电源灯（方块状态 playing）：排到服务器任务队列里，下一次处理任务时再改；那时已经重新登记成功（例如取出又放入）就不动。
     */
    private void scheduleLampOff(ServerLevel sl) {
        sl.getServer().tell(new TickTask(sl.getServer().getTickCount(), () -> {
            if (level != sl || !sl.isLoaded(worldPosition)) return;
            BlockState off = lampOffAfterFailedLoad(registered, isRemoved(), sl.getBlockState(worldPosition));
            if (off != null) sl.setBlock(worldPosition, off, Block.UPDATE_CLIENTS);
        }));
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
        if (!overrides.isEmpty() && !disc.isEmpty()) tag.put(TAG_OVERRIDES, overrides.save());
        tag.putInt(DeviceLayout.TAG, layout);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        disc = tag.contains(TAG_DISC) ? ItemStack.parseOptional(registries, tag.getCompound(TAG_DISC)) : ItemStack.EMPTY;
        playing = tag.getBoolean(TAG_PLAYING);
        layout = tag.contains(DeviceLayout.TAG) ? tag.getInt(DeviceLayout.TAG) : 0;
        overrides = disc.isEmpty() || !tag.contains(TAG_OVERRIDES) ? new PlayerOverrides() : PlayerOverrides.load(tag.getCompound(TAG_OVERRIDES));
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) { return saveCustomOnly(registries); }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
