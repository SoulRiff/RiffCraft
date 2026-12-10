package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.DeskKey;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;
import java.util.UUID;

/**
 * 四轨录音台：一台录音台 = 一首歌（歌存在世界目录，方块实体只记歌的 UUID）。
 * 放置者成为队长；拆掉时歌移到 orphaned/。红石：上升沿 = 播放，下降沿 = 停止，不受权限限制。
 * 右键：服务端保证有歌并把当前状态立即发给这个玩家；客户端打开操作面板（RecordingDeskScreen，不用容器菜单）。
 */
public class RecordingDeskBlock extends HorizontalDirectionalBlock implements EntityBlock {
    public static final MapCodec<RecordingDeskBlock> CODEC = simpleCodec(RecordingDeskBlock::new);
    /** 上一次看到的红石信号，用来判断边沿（外观不变）。 */
    public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
    /** 与 tools/gen_desk.py 的四级台阶一致（朝北）。 */
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.horizontal(
            new double[]{0, 0, 1.5, 16, 2.5, 15},
            new double[]{0, 0, 6, 16, 3, 15},
            new double[]{0, 0, 10, 16, 3.5, 15},
            new double[]{0, 0, 12.5, 16, 4.5, 15});

    public RecordingDeskBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(POWERED, false));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING, POWERED); }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        // 放在已有信号旁边（或在有信号时新建歌）不会自动播放：新歌是空的，记下当前信号，之后的变化才触发
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(POWERED, ctx.getLevel().hasNeighborSignal(ctx.getClickedPos()));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new RecordingDeskBlockEntity(pos, state); }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || !(placer instanceof Player p)) return;
        SongService songs = SongService.get();
        if (songs != null && level.getBlockEntity(pos) instanceof RecordingDeskBlockEntity be) {
            be.setSong(placed(songs, DeskKey.of(level, pos), p.getUUID()));
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide) {
            dev.riffcraft.client.ClientAccess.openRecordingDesk(pos);
        } else if (level.getBlockEntity(pos) instanceof RecordingDeskBlockEntity be) {
            be.ensureSong(player.getUUID());       // 例如 /setblock 放出来的录音台：第一个右键的人当队长
            SongService songs = SongService.get();
            if (songs != null) songs.sendState(DeskKey.of(level, pos), player.getUUID());   // 不等补发，面板马上有内容
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos from, boolean moving) {
        super.neighborChanged(state, level, pos, block, from, moving);
        if (level.isClientSide) return;
        boolean was = state.getValue(POWERED);
        boolean powered = redstoneLatch(SongService.get(), DeskKey.of(level, pos), was, level.hasNeighborSignal(pos), SongService.nowMs());
        if (powered != was) level.setBlock(pos, state.setValue(POWERED, powered), Block.UPDATE_CLIENTS);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        // 只在真正拆掉时转为孤立歌；同一方块换状态（例如红石信号）不算。区块卸载不走这里（见方块实体 setRemoved）。
        if (!level.isClientSide && !state.is(newState.getBlock())) {
            SongService songs = SongService.get();
            if (songs != null) broken(songs, DeskKey.of(level, pos));
        }
        super.onRemove(state, level, pos, newState, moved);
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
