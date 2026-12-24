package dev.riffcraft.block;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.block.multi.Cells;
import dev.riffcraft.block.multi.MultiblockRules;
import dev.riffcraft.block.multi.MultiblockShape;
import dev.riffcraft.jam.disc.DiscService;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.function.Consumer;

/**
 * 刻录机的方块实体（只在主格）：不存任何数据，只为挂方块实体渲染器（唱盘、刻纹头）。
 * 另记两样客户端的纯视觉状态（不存档、不同步）：唱盘停下时的角度、刻纹头平滑后的位置。
 * 区块载入时（服务器）：存档里残留的灯（例如导出途中服务器重启）在没有传输进行时熄掉。
 */
public class DiscBurnerBlockEntity extends BlockEntity implements DeviceLayout.Migrating {
    public DiscBurnerBlockEntity(BlockPos pos, BlockState state) {
        this(ModRegistry.DISC_BURNER_BE.get(), pos, state);
    }

    /** 测试用：方块实体类型由测试自己造。 */
    DiscBurnerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    // ───────────── 客户端的纯视觉状态 ─────────────

    private float platterDeg;
    private float head = Float.NaN;
    private long headMs;

    public float platterDeg() { return platterDeg; }

    public void platterDeg(float deg) { platterDeg = deg; }

    /** 上一帧刻纹头的位置（0…1，NaN = 还没画过）和那一帧的本机毫秒。 */
    public float head() { return head; }

    public long headMs() { return headMs; }

    public void head(float t, long ms) {
        head = t;
        headMs = ms;
    }

    /** 格局版本（{@link DeviceLayout}）；新建的是当前版本，读到老存档（没有 layout）时由 loadAdditional 改成 0。 */
    private int layout = DeviceLayout.CURRENT;

    /** 格局版本（老存档为 0）。 */
    int layout() { return layout; }

    /**
     * 老存档迁移（测试直接调）：layout 已是当前版本 → 返回 0；否则清掉老刻录机上排的两格（格 2、3），
     * 老格子已加载时记成当前版本。返回清掉的格数。
     */
    int migrateLayout(Cells w, Direction f, Consumer<BlockPos> clear) {
        if (layout >= DeviceLayout.CURRENT) return 0;
        int n = MultiblockRules.trimLegacy(w, MultiblockShape.LEGACY_BURNER, MultiblockShape.BURNER, worldPosition, f, clear);
        if (MultiblockRules.staleCellsLoaded(w, MultiblockShape.LEGACY_BURNER, MultiblockShape.BURNER, worldPosition, f)) {
            layout = DeviceLayout.CURRENT;
            setChanged();
        }
        return n;
    }

    /** 格局是不是还没迁完（老格子没清完）；清完才算迁完，没清完要重排。 */
    boolean pending() { return layout < DeviceLayout.CURRENT; }

    /** 服务端：真的清格子（setBlock 成空气，不掉落）；老格子还有没加载的，排 1 tick 后从方块的 tick 再来一遍（每次最多排一次）。 */
    @Override
    public void runLayoutMigration(ServerLevel sl) {
        if (!pending()) return;
        BlockState s = getBlockState();
        if (!(s.getBlock() instanceof DiscBurnerBlock b)) return;
        migrateLayout(b.cells(sl), s.getValue(DiscBurnerBlock.FACING), p -> sl.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL));
        if (pending()) sl.scheduleTick(worldPosition, b, 1);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt(DeviceLayout.TAG, layout);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        layout = tag.contains(DeviceLayout.TAG) ? tag.getInt(DeviceLayout.TAG) : 0;
    }

    /** 渲染包围盒（BER 每帧要，存着不再新建；方块实体的坐标、朝向不会变——朝向变了就是换了方块）。 */
    private AABB renderBox;

    /** 整套 2 × 1：主格和右边那格（随朝向）。 */
    public static AABB renderBox(BlockPos main, Direction facing) {
        AABB box = null;
        for (BlockPos p : MultiblockShape.BURNER.all(main, facing)) box = box == null ? new AABB(p) : box.minmax(new AABB(p));
        return box;
    }

    public AABB renderBox() {
        AABB b = renderBox;
        if (b == null) {
            BlockState s = getBlockState();
            Direction f = s.hasProperty(HorizontalDirectionalBlock.FACING) ? s.getValue(HorizontalDirectionalBlock.FACING) : Direction.NORTH;
            renderBox = b = renderBox(worldPosition, f);
        }
        return b;
    }

    @Override
    public void setLevel(Level level) {
        super.setLevel(level);
        if (level instanceof ServerLevel sl && layout < DeviceLayout.CURRENT) DeviceLayout.schedule(sl, this, () -> runLayoutMigration(sl));
        // 区块载入（读完 NBT 之后）：灯亮着但没有传输在进行 → 熄掉。载入时还不能改方块，排到服务器任务队列里
        if (level instanceof ServerLevel sl) {
            BlockState st = getBlockState();
            if (st.getBlock() instanceof DiscBurnerBlock && (st.getValue(DiscBurnerBlock.ACTIVE) || st.getValue(DiscBurnerBlock.PROGRESS) != 0)) {
                sl.getServer().tell(new TickTask(sl.getServer().getTickCount(), () -> {
                    if (this.level != sl || isRemoved() || !sl.isLoaded(worldPosition)) return;
                    SongService songs = SongService.get();
                    DiscService discs = songs == null ? null : songs.discService();
                    if (discs != null && discs.activeAt(DeskKey.of(sl, worldPosition))) return;
                    DiscBurnerBlock.setLamps(sl, worldPosition, false, 0);
                }));
            }
        }
    }
}
