package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import dev.riffcraft.client.ClientAccess;
import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import dev.riffcraft.signal.JackPicker;
import dev.riffcraft.signal.SignalGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/**
 * 放在地上的效果器。外观由 PedalBlockRenderer 按效果器物品模型画出。
 * 空手右键踩开关；潜行空手右键调旋钮。右侧是输入、左侧是输出（和真实效果器一致）。
 */
public class PedalBlock extends HorizontalDirectionalBlock implements EntityBlock, JackHost {
    public static final MapCodec<PedalBlock> CODEC = simpleCodec(PedalBlock::new);
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.horizontal(new double[]{4, 0, 3, 12, 3.5, 13});

    public PedalBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) { b.add(FACING); }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) { return RenderShape.ENTITYBLOCK_ANIMATED; }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new PedalBlockEntity(pos, state); }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!(level.getBlockEntity(pos) instanceof PedalBlockEntity be)) return InteractionResult.PASS;
        if (player.isSecondaryUseActive()) {
            if (level.isClientSide) ClientAccess.openPedalBlockScreen(pos);
        } else if (!level.isClientSide) {
            be.toggle();
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved) {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof PedalBlockEntity be && !be.pedal().isEmpty()) {
            Containers.dropItemStack(level, pos.getX() + 0.5, pos.getY() + 0.2, pos.getZ() + 0.5, be.pedal().copy());
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return level.getBlockEntity(pos) instanceof PedalBlockEntity be ? be.pedal().copy() : ItemStack.EMPTY;
    }

    // ---------- 插口 ----------
    @Override
    public Jack pickJack(BlockState state, BlockPos pos, Vec3 hit, CableType type) {
        return type.speaker() ? null : JackPicker.forPedal(JackHost.viewerX(state, pos, hit));
    }

    @Override
    public boolean hasJack(BlockState state, Jack jack) { return jack == Jack.IN || jack == Jack.OUT; }

    @Override
    public Vec3 jackPosition(BlockState state, BlockPos pos, Jack jack) {
        // 朝北模型：站在正面看，右手边是模型低 x
        return jack == Jack.IN ? JackHost.local(state, pos, 0.26, 2, 0.45) : JackHost.local(state, pos, 0.74, 2, 0.45);
    }

    @Override
    public SignalGraph.NodeKind nodeKind() { return SignalGraph.NodeKind.PEDAL; }
}
