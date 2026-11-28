package dev.riffcraft.block;

import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import dev.riffcraft.signal.SignalGraph;
import net.minecraft.world.phys.Vec3;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/** 4x12 箱体。箱头放在箱体正上方（同朝向）即组成音箱，最多叠两只箱体（全堆）。 */
public class CabinetBlock extends HorizontalDirectionalBlock implements JackHost {
    public static final MapCodec<CabinetBlock> CODEC = simpleCodec(CabinetBlock::new);
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.horizontal(new double[]{0, 0, 2.5, 16, 16, 14.5});

    public CabinetBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING); }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return SHAPES.get(state.getValue(FACING));
    }

    // ---------- 插口：背面的音箱输入 ----------
    @Override
    public Jack pickJack(BlockState state, BlockPos pos, Vec3 hit, CableType type) {
        return type.speaker() ? Jack.SPEAKER_IN : null;
    }

    @Override
    public boolean hasJack(BlockState state, Jack jack) { return jack == Jack.SPEAKER_IN; }

    @Override
    public Vec3 jackPosition(BlockState state, BlockPos pos, Jack jack) { return JackHost.local(state, pos, 0.5, 8, 0.92); }

    @Override
    public SignalGraph.NodeKind nodeKind() { return SignalGraph.NodeKind.AMP; }
}
