package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import dev.riffcraft.signal.SignalGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/** 无线接收器：手持吉他右键配对；32 格内不用拉线。正面有一个输出插口，接到效果器或箱头。 */
public class WirelessReceiverBlock extends HorizontalDirectionalBlock implements JackHost {
    public static final MapCodec<WirelessReceiverBlock> CODEC = simpleCodec(WirelessReceiverBlock::new);
    public static final double RANGE = 32;
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.horizontal(new double[]{5, 0, 5, 11, 3, 10}, new double[]{9.5, 3, 8, 10.5, 8, 9});

    public WirelessReceiverBlock(Properties props) {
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

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                              InteractionHand hand, BlockHitResult hit) {
        if (!(stack.getItem() instanceof GuitarItem)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (!level.isClientSide) {
            stack.set(ModRegistry.WIRELESS_PAIR.get(), pos.immutable());
            level.playSound(null, pos, SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.BLOCKS, 0.5f, 1.6f);
            player.displayClientMessage(Component.translatable("message.riffcraft.wireless_paired"), true);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public Jack pickJack(BlockState state, BlockPos pos, Vec3 hit, CableType type) { return type.speaker() ? null : Jack.OUT; }

    @Override
    public boolean hasJack(BlockState state, Jack jack) { return jack == Jack.OUT; }

    @Override
    public Vec3 jackPosition(BlockState state, BlockPos pos, Jack jack) { return JackHost.local(state, pos, 0.5, 1.5, 0.32); }

    @Override
    public SignalGraph.NodeKind nodeKind() { return SignalGraph.NodeKind.RECEIVER; }
}
