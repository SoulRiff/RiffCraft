package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import dev.riffcraft.block.multi.MultiblockBlock;
import dev.riffcraft.block.multi.MultiblockShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * 唱片刻录机（"GROOVEWELL GL-70"）：2 宽 × 1 高的设备，不再带机柜，坐在方块底面上，{@link MultiblockShape#BURNER}。
 * 格 0 = 主格（带一个不存数据的方块实体，只为挂 BER）：放刻录灯、进度灯和电平表的电子机架；格 1 在观众右手边：
 * 刻纹车床（唱盘、导轨和刻纹头，BER 画会动的部分）。改版前是 2 × 2 整套，老存档载入后由方块实体迁移掉上排两格
 * （见 {@link DiscBurnerBlockEntity#migrateLayout}）。
 * 右键任一格打开刻录机界面（导出、导入、§19 标签颜色）；谁都能用。
 * 方块状态 active（刻录灯）、progress（0–4，四颗进度灯）只在主格上有意义，由 {@link dev.riffcraft.jam.disc.DiscService}
 * 经 {@link #setLamps} 改。外观由 tools/gen_lathe.py 生成。
 */
public class DiscBurnerBlock extends MultiblockBlock {
    public static final MapCodec<DiscBurnerBlock> CODEC = simpleCodec(DiscBurnerBlock::new);
    /** 0 = 主格电子机架（观众左手边），1 = 右边的刻纹车床；2、3 是改版前上排的老格子（取值范围保持 0..3，载入后由主格迁移清掉）。 */
    public static final IntegerProperty CELL = IntegerProperty.create("cell", 0, 3);
    /** 有导出（或导入）在进行：刻录灯亮、唱盘转。 */
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");
    /** 进度 0–4：亮几颗进度灯，刻纹头走到哪。 */
    public static final IntegerProperty PROGRESS = IntegerProperty.create("progress", 0, 4);

    /**
     * 两格的碰撞箱（朝北、格内坐标），与 tools/gen_compact.py 一致：台面板（y 0…1，前后 z 0.5…15.5）贯穿两格；
     * 主格上是电子机架（连刻录灯到 16），格 1 上是唱盘、导轨和刻纹头（显微镜最高约 6.5）。
     */
    private static final List<Map<Direction, VoxelShape>> SHAPES = List.of(
            Shapes.horizontal(new double[]{0, 0, 0.5, 16, 1, 15.5}, new double[]{2, 1, 6, 15, 16, 14.5}),
            Shapes.horizontal(new double[]{0, 0, 0.5, 16, 1, 15.5}, new double[]{1, 1, 0.5, 16, 6.5, 15.5}));

    public DiscBurnerBlock(Properties props) {
        super(props, MultiblockShape.BURNER);
        registerDefaultState(defaultBlockState().setValue(ACTIVE, false).setValue(PROGRESS, 0));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected MultiblockShape legacyShape() { return MultiblockShape.LEGACY_BURNER; }

    @Override
    public IntegerProperty cellProperty() { return CELL; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        super.createBlockStateDefinition(b);
        b.add(ACTIVE, PROGRESS);
    }

    @Override
    protected VoxelShape cellShape(Direction facing, int cell) { return SHAPES.get(cell).get(facing); }

    @Override
    protected BlockEntity newMainEntity(BlockPos pos, BlockState state) { return new DiscBurnerBlockEntity(pos, state); }

    /** 右键任一格（空手或拿着东西都一样，原版在 useItemOn 返回 PASS_TO_DEFAULT 时走到这里）：客户端打开刻录机界面。 */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (cell(state) >= shape().size()) return InteractionResult.PASS;     // 改版前遗留的老格子：不开面板、不发状态
        if (level.isClientSide) {
            dev.riffcraft.client.ClientAccess.openDiscBurner(main(state, pos));
        } else if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
            // 把导入的状态（能不能导入、冷却、今日剩余、歌上限）单独发给打开界面的这一个玩家
            dev.riffcraft.jam.song.SongService songs = dev.riffcraft.jam.song.SongService.get();
            if (songs != null && songs.discService() != null) {
                songs.discService().sendBurnerState(sp.getUUID(), main(state, pos), dev.riffcraft.jam.song.SongService.nowMs());
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    // ───────────── 灯（服务器） ─────────────

    /** 灯要写成的方块状态：不是刻录机主格返回 null；值没变时原样返回同一个状态。progress 夹到 0–4。 */
    public static @Nullable BlockState lampState(BlockState st, boolean active, int progress) {
        if (!(st.getBlock() instanceof DiscBurnerBlock) || st.getValue(CELL) != 0) return null;
        return st.setValue(ACTIVE, active).setValue(PROGRESS, Math.max(0, Math.min(4, progress)));
    }

    /** 真正的换灯：主格已加载、确实是刻录机主格、值不同才 setBlock（只通知客户端，不触发邻居更新，不换方块实体）。 */
    public static void setLamps(@Nullable ServerLevel level, BlockPos main, boolean active, int progress) {
        if (level == null || !level.isLoaded(main)) return;
        BlockState st = level.getBlockState(main);
        BlockState next = lampState(st, active, progress);
        if (next != null && next != st) level.setBlock(main, next, Block.UPDATE_CLIENTS);
    }
}
