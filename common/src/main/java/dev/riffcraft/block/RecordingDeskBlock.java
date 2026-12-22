package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.block.multi.MultiblockBlock;
import dev.riffcraft.block.multi.MultiblockShape;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import dev.riffcraft.signal.SignalGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 四轨录音台：一台录音台 = 一首歌（歌存在世界目录，方块实体只记歌的 UUID）。
 * 设备改版后是单格主机（只剩 4 轨机和灯箱，{@link MultiblockShape#DESK}；监听音箱是另外的方块 {@link MonitorSpeakerBlock}），
 * 方块实体在主格（cell 0）上，歌的 DeskKey 就是主格坐标。改版前的 2×2 整套载入后由方块实体一次性迁移成单格
 * （老格子清掉、不掉落，掉 2 个监听音箱补偿，见 {@link RecordingDeskBlockEntity#migrateLayout}）。
 * 放置者成为队长；拆掉时歌移到 orphaned/。红石（只看主格）：上升沿 = 播放，下降沿 = 停止，不受权限限制。
 * 录音台也是吉他信号链的终点（JackHost，插口在主格背面）：乐器线 / 跳线接 IN，音箱线接 SPEAKER_IN；
 * 潜行 + 吉他右键 = 无线配对（写 WIRELESS_PAIR，和无线接收器同一组件），由 GuitarItem.useOn 处理（原版潜行持物不走方块的 use）。
 * 右键：服务端保证有歌并把当前状态立即发给这个玩家；客户端打开操作面板（RecordingDeskScreen，不用容器菜单）。
 * 方块状态 playing / rec 只在主格上有意义（multipart 按它们换灯），由服务器在状态变化时改。
 */
public class RecordingDeskBlock extends MultiblockBlock implements JackHost {
    /** 接入范围（格）：吉他无线配对录音台、客户端解析信号链都用它；服务器用 SongService.RECORD_RANGE，同值。 */
    public static final double LINK_RANGE = 32;
    public static final MapCodec<RecordingDeskBlock> CODEC = simpleCodec(RecordingDeskBlock::new);
    /** 取值范围保持 0..3（老存档里的老格子仍是合法状态）；现在的形状只有格 0，其余是待迁移清掉的老格子。 */
    public static final IntegerProperty CELL = IntegerProperty.create("cell", 0, 3);
    /** 上一次看到的红石信号，用来判断边沿（外观不变）。 */
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    /** 在放：PLAY 绿灯常亮。 */
    public static final BooleanProperty PLAYING = BooleanProperty.create("playing");
    /** 录音状态：recording 时 REC 红灯常亮；预备拍、上传中的闪灯由方块实体渲染器画。 */
    public static final EnumProperty<DeskRec> REC = EnumProperty.create("rec", DeskRec.class);

    /**
     * 主机的碰撞箱 / 选中框（朝北、格内坐标，单位 1/16 格），与 tools/gen_compact.py 一致：4 轨机本体（高 4.5、前后 z 1.5…15），
     * 后面一根杆撑着 REC / PLAY 灯箱（y 8…12，z 14…16）。单格，坐在方块底面上。
     */
    private static final Map<Direction, VoxelShape> SHAPE = Shapes.horizontal(
            new double[]{0, 0, 1.5, 16, 4.5, 15},
            new double[]{7.5, 4.5, 15, 8.5, 8, 16},
            new double[]{0.5, 8, 14, 15.5, 12, 16});

    public RecordingDeskBlock(Properties props) {
        super(props, MultiblockShape.DESK);
        registerDefaultState(defaultBlockState().setValue(POWERED, false).setValue(PLAYING, false).setValue(REC, DeskRec.OFF));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected MultiblockShape legacyShape() { return MultiblockShape.LEGACY_DESK; }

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
    protected VoxelShape cellShape(Direction facing, int cell) { return SHAPE.get(facing); }

    @Override
    protected BlockEntity newMainEntity(BlockPos pos, BlockState state) { return new RecordingDeskBlockEntity(pos, state); }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || cell(state) != 0) return;
        if (!(level.getBlockEntity(pos) instanceof RecordingDeskBlockEntity be)) return;
        SongService songs = SongService.get();
        if (songs != null && placer instanceof Player p) be.setSong(placed(songs, DeskKey.of(level, pos), p.getUUID()));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (cell(state) >= shape().size()) return InteractionResult.PASS;     // 改版前遗留的老格子：不开面板、不发状态
        BlockPos main = main(state, pos);
        if (level.isClientSide) {
            dev.riffcraft.client.ClientAccess.openRecordingDesk(main);
        } else if (level.getBlockEntity(main) instanceof RecordingDeskBlockEntity be) {
            be.ensureSong(player.getUUID());       // 例如 /setblock 放出来的录音台：第一个右键的人当队长
            SongService songs = SongService.get();
            if (songs != null) songs.sendState(DeskKey.of(level, main), player.getUUID());   // 不等补发，面板马上有内容
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** 吉他 useOn 是否该配对录音台：潜行 + 点的是录音台（纯逻辑，测试直接调）。 */
    public static boolean pairsOnUse(boolean sneaking, Block clicked) { return sneaking && clicked instanceof RecordingDeskBlock; }

    /** 把吉他和录音台主格配对（服务端调用）。 */
    public static void pair(Level level, BlockState state, BlockPos pos, Player player, ItemStack guitar) {
        BlockPos main = main(state, pos);
        guitar.set(ModRegistry.WIRELESS_PAIR.get(), main.immutable());
        level.playSound(null, main, SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.BLOCKS, 0.5f, 1.6f);
        player.displayClientMessage(Component.translatable("message.riffcraft.desk_paired"), true);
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
        // 主机背面（朝北模型 z 靠近 1 的一侧，机身高 4.5、后沿 z 15），线路输入在右、乐器输入在左
        return JackHost.local(state, pos, jack == Jack.SPEAKER_IN ? JACK_X_SPEAKER : JACK_X_IN, JACK_Y, JACK_Z);
    }

    // 插口落点（像素 / 16 的方块局部坐标）：背板 z = 15/16 外 0.2 像素；高 2.5 在机身最后一级（y 0.5…4.5）中间；
    // x 离开 7.5…8.5 的灯箱杆（杆和底座 6.5…9.5，z 15…16）
    static final double JACK_X_SPEAKER = 0.35, JACK_X_IN = 0.65, JACK_Y = 2.5, JACK_Z = 0.95;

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
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        super.onPlace(state, level, pos, oldState, moved);
        // 换状态（灯、红石）不算放下；这里方块实体还没建，排到之后再算（载入的主机由方块实体 setLevel 排）
        if (level instanceof ServerLevel sl && cell(state) == 0 && !oldState.is(this)) {
            DeviceLayout.scheduleAt(sl, pos, () -> repairAround(sl, pos, SpeakerPairing.RANGE * 2, List.of()));
        }
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        // 只在主格真正拆掉时转为孤立歌；同一方块换状态（例如红石信号、灯）不算。区块卸载不走这里（见方块实体 setRemoved）。
        if (!level.isClientSide && cell(state) == 0 && !state.is(newState.getBlock())) {
            SongService songs = SongService.get();
            if (songs != null) broken(songs, DeskKey.of(level, pos));
        }
        // 主机拆掉：它配的音箱熄灯，和它共用候选音箱的别的主机重新核对（此刻方块已是新状态，扫描看不到它自己）
        if (level instanceof ServerLevel sl && cell(state) == 0 && !state.is(newState.getBlock())) {
            List<BlockPos> freed = level.getBlockEntity(pos) instanceof RecordingDeskBlockEntity be ? be.speakers().positions() : List.of();
            DeviceLayout.scheduleAt(sl, pos, () -> repairAround(sl, pos, SpeakerPairing.RANGE * 2, freed));
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    // ───────────── 监听音箱配对（服务端；纯规则在 SpeakerPairing） ─────────────

    /**
     * 这个位置的区块此刻已经在内存里（getChunkNow 不会等区块、也不会载入）：isLoaded 只看票据等级，
     * 区块还在加载中时 getBlockState 会让服务器主线程阻塞等它，所以配对的扫描一律用这个。
     */
    static boolean chunkNow(ServerLevel sl, BlockPos p) { return sl.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4) != null; }

    /** 这个状态是主机（cell 0）：改版前遗留的老格子（格号 ≥ 形状大小）不算。 */
    static boolean isHost(BlockState s) { return s.getBlock() instanceof RecordingDeskBlock b && b.cell(s) == 0; }

    /**
     * 重算一台主机的配对并存下来（只扫已加载的区块，绝不载入区块）：扫以主机为中心 ±2 格的音箱和 ±4 格的别的主机
     * （离音箱 ≤ 2 的主机最远在 4 格外）。返回涉及的音箱位置（旧的 + 新的），调用者再统一刷新它们的 PAIRED 灯。
     */
    private static Set<BlockPos> repairOne(ServerLevel sl, BlockPos host) {
        Set<BlockPos> touched = new HashSet<>();
        BlockState hs = sl.getBlockState(host);
        if (!isHost(hs) || !(sl.getBlockEntity(host) instanceof RecordingDeskBlockEntity be)) return touched;
        List<BlockPos> speakers = new ArrayList<>(), others = new ArrayList<>();
        int r = SpeakerPairing.RANGE * 2;
        for (BlockPos p : BlockPos.betweenClosed(host.offset(-r, -r, -r), host.offset(r, r, r))) {
            if (p.equals(host) || !chunkNow(sl, p)) continue;
            BlockState s = sl.getBlockState(p);
            if (s.getBlock() instanceof MonitorSpeakerBlock) {
                if (SpeakerPairing.inRange(host, p)) speakers.add(p.immutable());
            } else if (isHost(s)) {
                others.add(p.immutable());
            }
        }
        Direction f = hs.getValue(FACING);
        SpeakerPairing.Pair old = be.speakers();
        SpeakerPairing.Pair next = SpeakerPairing.merge(host, f, old, SpeakerPairing.choose(host, f, speakers, others), p -> chunkNow(sl, p));
        be.setSpeakers(next);
        touched.addAll(old.positions());
        touched.addAll(next.positions());
        return touched;
    }

    /** 重算一台主机的配对，并刷新涉及的音箱的 PAIRED 灯。 */
    public static void repair(ServerLevel sl, BlockPos host) {
        syncPaired(sl, repairOne(sl, host));
    }

    /**
     * 重算 center 周围 reach 格（每轴）内所有已加载主机的配对，再刷新涉及的音箱灯；extra 是额外要刷新的音箱位置
     * （例如刚拆掉的主机原来配的音箱）。配对只由世界里的音箱和主机位置决定，和各主机的先后无关，所以一遍就一致：
     * 放 / 拆音箱用 reach = 2（只有范围里有它的主机受影响），放 / 拆主机用 reach = 4（共用候选音箱的主机都在 4 格内）。
     */
    public static void repairAround(ServerLevel sl, BlockPos center, int reach, Collection<BlockPos> extra) {
        Set<BlockPos> touched = new HashSet<>(extra);
        for (BlockPos p : BlockPos.betweenClosed(center.offset(-reach, -reach, -reach), center.offset(reach, reach, reach))) {
            if (chunkNow(sl, p) && isHost(sl.getBlockState(p))) touched.addAll(repairOne(sl, p.immutable()));
        }
        syncPaired(sl, touched);
    }

    /** 音箱的 PAIRED 灯 = 范围内有主机把它配上了。只改已加载的音箱；同一方块换状态不会再触发配对（见 MonitorSpeakerBlock）。 */
    private static void syncPaired(ServerLevel sl, Collection<BlockPos> speakers) {
        for (BlockPos sp : speakers) {
            if (!chunkNow(sl, sp)) continue;
            BlockState s = sl.getBlockState(sp);
            if (!(s.getBlock() instanceof MonitorSpeakerBlock)) continue;
            boolean paired = false;
            for (BlockPos p : BlockPos.betweenClosed(sp.offset(-2, -2, -2), sp.offset(2, 2, 2))) {
                if (chunkNow(sl, p) && isHost(sl.getBlockState(p))
                        && sl.getBlockEntity(p) instanceof RecordingDeskBlockEntity be && be.speakers().contains(sp)) {
                    paired = true;
                    break;
                }
            }
            if (s.getValue(MonitorSpeakerBlock.PAIRED) != paired) sl.setBlock(sp, s.setValue(MonitorSpeakerBlock.PAIRED, paired), Block.UPDATE_ALL);
        }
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
