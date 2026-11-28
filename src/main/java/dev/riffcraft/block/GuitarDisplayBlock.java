package dev.riffcraft.block;

import dev.riffcraft.item.GuitarItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/** 吉他展示方块的共同部分：朝向、放琴/取琴、拆掉掉出吉他。holder(pos) 给出存吉他的那一格（展示柜是下半格）。 */
public abstract class GuitarDisplayBlock extends HorizontalDirectionalBlock implements EntityBlock {
    private final Map<Direction, VoxelShape> shapes;

    protected GuitarDisplayBlock(Properties props, double[] box) {
        super(props);
        this.shapes = Shapes.horizontal(box);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING); }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return shapes.get(state.getValue(FACING));
    }

    /** 存吉他的那一格。 */
    protected BlockPos holder(BlockState state, BlockPos pos) { return pos; }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new GuitarDisplayBlockEntity(pos, state); }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        if (!(level.getBlockEntity(holder(state, pos)) instanceof GuitarDisplayBlockEntity be)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (DisplayRules.decide(!be.getGuitar().isEmpty(), stack.getItem() instanceof GuitarItem, stack.isEmpty()) != DisplayRules.Action.PLACE) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide) {
            be.setGuitar(stack.copyWithCount(1));
            stack.shrink(1);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!(level.getBlockEntity(holder(state, pos)) instanceof GuitarDisplayBlockEntity be)) return InteractionResult.PASS;
        boolean emptyHand = player.getMainHandItem().isEmpty();
        if (DisplayRules.decide(!be.getGuitar().isEmpty(), false, emptyHand) != DisplayRules.Action.TAKE) return InteractionResult.PASS;
        if (!level.isClientSide) {
            player.setItemInHand(InteractionHand.MAIN_HAND, be.getGuitar().copy());
            be.setGuitar(ItemStack.EMPTY);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (DisplayRules.dropOnRemove(state.is(newState.getBlock())) && level.getBlockEntity(pos) instanceof GuitarDisplayBlockEntity be
                && !be.getGuitar().isEmpty()) {
            Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, be.getGuitar().copy());
            be.setGuitar(ItemStack.EMPTY);
        }
        super.onRemove(state, level, pos, newState, moved);
    }
}
