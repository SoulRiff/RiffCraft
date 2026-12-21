package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/**
 * 监听音箱：录音台主机的配套音箱，单格普通方块（6.5 × 10 × 8 单位的箱体，落地居中）。
 * 正面朝向放置它的玩家。paired 表示已被某台录音台主机配对（电源灯亮蓝）；配对由主机算出，这里只存结果。
 * 外观由 tools/gen_compact.py 生成。
 */
public class MonitorSpeakerBlock extends HorizontalDirectionalBlock {
    public static final MapCodec<MonitorSpeakerBlock> CODEC = simpleCodec(MonitorSpeakerBlock::new);
    /** 已配对：电源灯亮。 */
    public static final BooleanProperty PAIRED = BooleanProperty.create("paired");

    /** 朝北时的箱体：x 5–11.5、y 0–10、z 4–12（与 tools/gen_compact.py 一致）。 */
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.horizontal(new double[]{5, 0, 4, 11.5, 10, 12});

    public MonitorSpeakerBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(PAIRED, false));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING, PAIRED); }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
    }

    public static VoxelShape shapeFor(Direction facing) { return SHAPES.get(facing); }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return shapeFor(state.getValue(FACING));
    }
}
