package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import dev.riffcraft.signal.SignalGraph;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import dev.riffcraft.block.multi.Cells;
import dev.riffcraft.block.multi.MultiblockBlock;
import dev.riffcraft.block.multi.MultiblockRules;
import dev.riffcraft.block.multi.MultiblockShape;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 四轨录音台：一台录音台 = 一首歌（歌存在世界目录，方块实体只记歌的 UUID）。
 * J3 起是 2 宽 × 2 高的整套摆设（§18：录音桌 + 居中的 4 轨机 + 两侧监听音箱，{@link MultiblockShape#DESK}），
 * 只有主格（cell 0）有方块实体，歌的 DeskKey 就是主格坐标；任一格右键都转发到主格。
 * 放置者成为队长；拆掉时歌移到 orphaned/。红石（只看主格）：上升沿 = 播放，下降沿 = 停止，不受权限限制。
 * 录音台也是吉他信号链的终点（JackHost，插口在主格背面）：乐器线 / 跳线接 IN，音箱线接 SPEAKER_IN；
 * 潜行 + 手持吉他右键 = 无线配对（写 WIRELESS_PAIR，和无线接收器同一组件）。
 * 右键：服务端保证有歌并把当前状态立即发给这个玩家；客户端打开操作面板（RecordingDeskScreen，不用容器菜单）。
 * 方块状态 playing / rec 只在主格上有意义（multipart 按它们换灯），由服务器在状态变化时改。
 * J2 的单格旧存档：方块实体没有 multi 标记，载入后主格检查一次，能长成整套就补上其余三格，否则保持只有主格（构建者决定 13）。
 */
public class RecordingDeskBlock extends MultiblockBlock implements JackHost {
    /** 接入范围（格）：吉他无线配对录音台、客户端解析信号链都用它；服务器用 SongService.RECORD_RANGE，同值。 */
    public static final double LINK_RANGE = 32;
    public static final MapCodec<RecordingDeskBlock> CODEC = simpleCodec(RecordingDeskBlock::new);
    public static final IntegerProperty CELL = IntegerProperty.create("cell", 0, 3);
    /** 上一次看到的红石信号，用来判断边沿（外观不变）。 */
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    /** 在放：PLAY 绿灯常亮。 */
    public static final BooleanProperty PLAYING = BooleanProperty.create("playing");
    /** 录音状态：recording 时 REC 红灯常亮；预备拍、上传中的闪灯由方块实体渲染器画。 */
    public static final EnumProperty<DeskRec> REC = EnumProperty.create("rec", DeskRec.class);

    // 整套的尺寸（朝北、格内坐标，单位 1/16 格），与 tools/gen_desk.py 一致
    private static final double TABLE_TOP = 12;                       // 录音桌 0.75 m
    private static final double[] TABLE = {0, 0, 0, 16, TABLE_TOP, 16};
    private static final double SPEAKER_TOP = TABLE_TOP + 10 - 16;    // 音箱高 10，伸进上排 6
    private static final double SPEAKER_Z0 = 3, SPEAKER_Z1 = 12;      // 音箱深 8，向内转的台阶再退 1
    private static final double[] SPEAKER_LOW_L = {9.5, TABLE_TOP, SPEAKER_Z0, 16, 16, SPEAKER_Z1};
    private static final double[] SPEAKER_LOW_R = {0, TABLE_TOP, SPEAKER_Z0, 6.5, 16, SPEAKER_Z1};
    private static final double[] SPEAKER_HIGH_L = {9.5, 0, SPEAKER_Z0, 16, SPEAKER_TOP, SPEAKER_Z1};
    private static final double[] SPEAKER_HIGH_R = {0, 0, SPEAKER_Z0, 6.5, SPEAKER_TOP, SPEAKER_Z1};

    // 灯箱（tools/gen_desk.py 的 SIGN_BOX / SIGN_POLE）：整套 x −7.5…7.5、y 21…25、z 14…16，杆 x −0.5…0.5、z 15…16。
    // 这里按格内坐标拆到两侧：主格那半是整套 x 0…，格 1 那半是整套 x + 16。
    private static final double[] SIGN_HIGH_L = {0, 21 - 16, 14, 7.5, 25 - 16, 16};
    private static final double[] SIGN_HIGH_R = {8.5, 21 - 16, 14, 16, 25 - 16, 16};
    private static final double[] POLE_HIGH_L = {0, 0, 15, 0.5, 21 - 16, 16};
    private static final double[] POLE_HIGH_R = {15.5, 0, 15, 16, 21 - 16, 16};
    private static final double[] POLE_LOW_L = {0, TABLE_TOP + 0.5, 15, 0.5, 16, 16};
    private static final double[] POLE_LOW_R = {15.5, TABLE_TOP + 0.5, 15, 16, 16, 16};
    private static final double[] POLE_BASE_L = {0, TABLE_TOP, 15, 1.5, TABLE_TOP + 0.5, 16};     // 底座 x −1.5…1.5
    private static final double[] POLE_BASE_R = {14.5, TABLE_TOP, 15, 16, TABLE_TOP + 0.5, 16};

    /** 4 轨机的四级台阶（J2 的 TIERS：前后范围、顶面高度，坐在桌面上），最后一级伸进上排 0.5。 */
    private static final double[][] TIERS = {{1.5, 6, 2.5}, {6, 10, 3}, {10, 12.5, 3.5}, {12.5, 15, 4.5}};

    /** 一格的碰撞箱：extra 加上 4 轨机台阶在本格里 x0…x1 的那一段（下排到 16 为止，上排是伸出来的部分）。 */
    private static Map<Direction, VoxelShape> cellBoxes(boolean upper, double x0, double x1, double[]... extra) {
        List<double[]> boxes = new ArrayList<>(List.of(extra));
        for (double[] t : TIERS) {
            double top = TABLE_TOP + t[2];
            if (!upper) boxes.add(new double[]{x0, TABLE_TOP, t[0], x1, Math.min(top, 16), t[1]});
            else if (top > 16) boxes.add(new double[]{x0, 0, t[0], x1, top - 16, t[1]});
        }
        return Shapes.horizontal(boxes.toArray(double[][]::new));
    }

    /**
     * 各格的碰撞箱（朝北、格内坐标），与 tools/gen_desk.py 一致：下排是录音桌（实心到桌面）+ 桌面上的 4 轨机台阶和音箱下部；
     * 上排只包住音箱上部、4 轨机露出来的电平表桥顶和后部的灯箱（连杆），玩家从中间仍能看到、够到 4 轨机。
     * 整套坐标里 4 轨机在 x −8…8，左音箱（观众左手边，主格）x 9.5…16，右音箱（格 1）x −16…−9.5。
     */
    private static final List<Map<Direction, VoxelShape>> SHAPES = List.of(
            cellBoxes(false, 0, 8, TABLE, SPEAKER_LOW_L, POLE_BASE_L, POLE_LOW_L),
            cellBoxes(false, 8, 16, TABLE, SPEAKER_LOW_R, POLE_BASE_R, POLE_LOW_R),
            cellBoxes(true, 0, 8, SPEAKER_HIGH_L, SIGN_HIGH_L, POLE_HIGH_L),
            cellBoxes(true, 8, 16, SPEAKER_HIGH_R, SIGN_HIGH_R, POLE_HIGH_R));

    public RecordingDeskBlock(Properties props) {
        super(props, MultiblockShape.DESK);
        registerDefaultState(defaultBlockState().setValue(POWERED, false).setValue(PLAYING, false).setValue(REC, DeskRec.OFF));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    public IntegerProperty cellProperty() { return CELL; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        super.createBlockStateDefinition(b);
        b.add(POWERED, PLAYING, REC);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState s = super.getStateForPlacement(ctx);
        // 放在已有信号旁边（或在有信号时新建歌）不会自动播放：新歌是空的，记下当前信号，之后的变化才触发
        return s == null ? null : s.setValue(POWERED, ctx.getLevel().hasNeighborSignal(ctx.getClickedPos()));
    }

    @Override
    protected VoxelShape cellShape(Direction facing, int cell) { return SHAPES.get(cell).get(facing); }

    @Override
    protected BlockEntity newMainEntity(BlockPos pos, BlockState state) { return new RecordingDeskBlockEntity(pos, state); }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);       // 先补上其余三格
        if (level.isClientSide || cell(state) != 0) return;
        if (!(level.getBlockEntity(pos) instanceof RecordingDeskBlockEntity be)) return;
        be.markMulti();                                            // 新放的一开始就是整套
        SongService songs = SongService.get();
        if (songs != null && placer instanceof Player p) be.setSong(placed(songs, DeskKey.of(level, pos), p.getUUID()));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        BlockPos main = main(state, pos);
        // 潜行 + 手持吉他右键 = 和录音台无线配对（原版潜行持物时只走 useWithoutItem）；不潜行照常开面板
        if (player.isSecondaryUseActive()) {
            ItemStack guitar = player.getOffhandItem().getItem() instanceof GuitarItem ? player.getOffhandItem()
                    : player.getMainHandItem().getItem() instanceof GuitarItem ? player.getMainHandItem() : ItemStack.EMPTY;
            if (!guitar.isEmpty()) {
                if (!level.isClientSide) {
                    guitar.set(ModRegistry.WIRELESS_PAIR.get(), main.immutable());
                    level.playSound(null, main, SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.BLOCKS, 0.5f, 1.6f);
                    player.displayClientMessage(Component.translatable("message.riffcraft.desk_paired"), true);
                }
                return InteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        if (level.isClientSide) {
            dev.riffcraft.client.ClientAccess.openRecordingDesk(main);
        } else if (level.getBlockEntity(main) instanceof RecordingDeskBlockEntity be) {
            be.ensureSong(player.getUUID());       // 例如 /setblock 放出来的录音台：第一个右键的人当队长
            SongService songs = SongService.get();
            if (songs != null) songs.sendState(DeskKey.of(level, main), player.getUUID());   // 不等补发，面板马上有内容
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    // ───────────── 插口（JackHost）：录音台是信号链的终点，插口在主格背面 ─────────────

    @Override
    public BlockPos masterPos(BlockState state, BlockPos pos) { return main(state, pos); }

    @Override
    public @Nullable Jack pickJack(BlockState state, BlockPos pos, Vec3 hit, CableType type) {
        return type.speaker() ? Jack.SPEAKER_IN : Jack.IN;
    }

    @Override
    public boolean hasJack(BlockState state, Jack jack) { return cell(state) == 0 && (jack == Jack.IN || jack == Jack.SPEAKER_IN); }

    @Override
    public Vec3 jackPosition(BlockState state, BlockPos pos, Jack jack) {
        // 主格桌面背面（朝北模型 z 靠近 1 的一侧），线路输入在右、乐器输入在左
        return JackHost.local(state, pos, jack == Jack.SPEAKER_IN ? 0.35 : 0.65, 6, 0.97);
    }

    @Override
    public SignalGraph.NodeKind nodeKind() { return SignalGraph.NodeKind.DESK; }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moving) {
        super.neighborChanged(state, level, pos, block, from, moving);
        if (level.isClientSide || cell(state) != 0) return;
        boolean was = state.getValue(POWERED);
        boolean powered = redstoneLatch(SongService.get(), DeskKey.of(level, pos), was, level.hasNeighborSignal(pos), SongService.nowMs());
        // 重新读方块状态：redstoneLatch 里歌开始 / 停止时服务已经改过灯（playing），不能用旧的 state 把灯盖回去
        BlockState now = level.getBlockState(pos);
        if (powered != was && now.is(this)) level.setBlock(pos, now.setValue(POWERED, powered), Block.UPDATE_CLIENTS);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        // 只在主格真正拆掉时转为孤立歌；同一方块换状态（例如红石信号、灯）不算。区块卸载不走这里（见方块实体 setRemoved）。
        if (!level.isClientSide && cell(state) == 0 && !state.is(newState.getBlock())) {
            SongService songs = SongService.get();
            if (songs != null) broken(songs, DeskKey.of(level, pos));
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    // ───────────── J2 旧存档迁移 ─────────────

    /** 迁移看到的主格方块实体（游戏里是 {@link RecordingDeskBlockEntity}，测试用假的）。 */
    public interface LegacyState {
        /** 已是 2×2 整套（NBT multi = 1）。 */
        boolean multi();

        /** 记下"已是整套"（写 multi = 1）。 */
        void markMulti();

        /** 这次载入里第一次问时返回 true，之后都是 false（只打一次日志）。 */
        boolean firstLoneNotice();
    }

    @Override
    protected boolean legacy(Level level, BlockPos main) {
        return level.getBlockEntity(main) instanceof RecordingDeskBlockEntity be && isLegacy(be);
    }

    @Override
    protected void filled(ServerLevel level, BlockPos main, BlockState state) {
        if (level.getBlockEntity(main) instanceof RecordingDeskBlockEntity be) afterFill(cells(level), main, state.getValue(FACING), be);
    }

    @Override
    protected void keptLone(ServerLevel level, BlockPos main) {
        if (level.getBlockEntity(main) instanceof RecordingDeskBlockEntity be && afterLone(be)) {
            RiffCraft.LOG.warn("Recording desk at {} cannot grow to its 2x2 set (blocked); break and re-place it", main);
        }
    }

    /** 没有 multi 标记的是 J2 的单格旧录音台（或 /setblock 放出来的主格）。 */
    static boolean isLegacy(LegacyState d) { return !d.multi(); }

    /** 补格之后（或旧录音台本来就完整）：四格真的都在、都已加载才写 multi；否则保持旧录音台，下次检查再补。 */
    static void afterFill(Cells w, BlockPos main, Direction f, LegacyState d) {
        if (grown(w, main, f)) d.markMulti();
    }

    /** 四格都已加载、都是这一套（同朝向、格号对）。先看加载再看方块，不会因为查格子去同步载入区块。 */
    static boolean grown(Cells w, BlockPos main, Direction f) {
        for (int i = 0; i < MultiblockShape.DESK.size(); i++) {
            BlockPos p = MultiblockShape.DESK.cellPos(main, f, i);
            if (!w.loaded(p) || !w.isCell(p, f, i)) return false;
        }
        return true;
    }

    /** 长不成整套：返回这次要不要打日志（每次载入只打一次）。 */
    static boolean afterLone(LegacyState d) { return d.firstLoneNotice(); }

    /**
     * 录音台主格检查（纯逻辑，测试直接调）：multiFlag = 方块实体的 multi 标记。没有标记的是 J2 的单格旧录音台，
     * 缺格都能放就 FILL、有一格被占就 KEEP_LONE；有标记的整套缺了格就 DESTROY（只掉一个物品）。
     * 与 {@link #legacy} + 基类 tick 的判断相同。
     */
    static MultiblockRules.MainCheck legacyCheck(Cells w, BlockPos main, Direction f, boolean multiFlag) {
        return MultiblockRules.mainCheck(w, MultiblockShape.DESK, main, f, !multiFlag);
    }

    // ───────────── 与歌服务的约定（纯逻辑，测试直接调用） ─────────────

    /** 放置：新建一首歌，放置者是队长。 */
    static UUID placed(SongService songs, DeskKey key, UUID placer) {
        return songs.create(key, placer);
    }

    /**
     * 红石锁存：上次信号 was、这次 now；只在边沿上让歌播放 / 停止（songs 为 null 时只跟踪信号）。
     * @return 新的 POWERED 值。
     */
    static boolean redstoneLatch(SongService songs, DeskKey key, boolean was, boolean now, long nowMs) {
        if (was != now && songs != null) songs.redstone(key, now, nowMs);
        return now;
    }

    /** 拆掉：歌转为孤立。 */
    static void broken(SongService songs, DeskKey key) {
        songs.orphan(key);
    }
}
