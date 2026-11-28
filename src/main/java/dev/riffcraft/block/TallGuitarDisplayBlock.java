package dev.riffcraft.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/** 两格高的吉他展示方块（展示柜、三脚架）：像门一样上下两半，吉他存在下半格。拆任意一半两半都拆掉，吉他只掉一次。
 * 上下两半的模型各自都在一格之内（光影/Sodium 下超出方块范围的模型不会完整渲染）。 */
public abstract class TallGuitarDisplayBlock extends GuitarDisplayBlock {
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;

    protected TallGuitarDisplayBlock(Properties props, double[] box) {
        super(props, box);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(HALF, DoubleBlockHalf.LOWER));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING, HALF); }

    private static boolean upper(BlockState s) { return s.getValue(HALF) == DoubleBlockHalf.UPPER; }

    @Override
    protected BlockPos holder(BlockState state, BlockPos pos) { return upper(state) ? pos.below() : pos; }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return upper(state) ? null : new GuitarDisplayBlockEntity(pos, state);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockPos pos = ctx.getClickedPos();
        Level level = ctx.getLevel();
        if (pos.getY() >= level.getMaxBuildHeight() - 1 || !level.getBlockState(pos.above()).canBeReplaced(ctx)) return null;
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite()).setValue(HALF, DoubleBlockHalf.LOWER);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        level.setBlock(pos.above(), state.setValue(HALF, DoubleBlockHalf.UPPER), 3);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        BlockPos other = pos.above(DisplayRules.otherHalf(upper(state)));
        BlockState os = level.getBlockState(other);
        if (os.is(this) && os.getValue(HALF) != state.getValue(HALF)) {
            if (upper(state) && !player.isCreative() && !level.isClientSide) {
                // 生存模式挖上半格：把下半格当作正常挖掉，由它掉出方块物品（掉落表只认下半格）和里面的吉他
                level.destroyBlock(other, true, player);
            } else {
                level.setBlock(other, Blocks.AIR.defaultBlockState(), 35);   // 另一半不掉落方块物品（吉他由下半格 onRemove 掉出）
                level.levelEvent(player, 2001, other, Block.getId(os));
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction dir, BlockState neighbor, net.minecraft.world.level.LevelAccessor level,
                                     BlockPos pos, BlockPos npos) {
        // 另一半没了（被炸掉等）就跟着消失
        if (dir.getAxis() == Direction.Axis.Y && (dir == Direction.UP) == !upper(state)
                && !(neighbor.is(this) && neighbor.getValue(HALF) != state.getValue(HALF))) {
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, dir, neighbor, level, pos, npos);
    }
}
