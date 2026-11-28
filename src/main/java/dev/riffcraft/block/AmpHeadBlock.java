package dev.riffcraft.block;

import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import dev.riffcraft.signal.SignalGraph;
import net.minecraft.world.phys.Vec3;
import com.mojang.serialization.MapCodec;
import dev.riffcraft.client.ClientAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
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

/** 英式 100W 箱头。右键打开面板调节旋钮。 */
public class AmpHeadBlock extends HorizontalDirectionalBlock implements EntityBlock, JackHost {
    public static final MapCodec<AmpHeadBlock> CODEC = simpleCodec(AmpHeadBlock::new);
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.horizontal(
            new double[]{0, 0, 4.5, 16, 7.5, 12.5},
            new double[]{5, 7.5, 8, 11, 8.5, 9});

    private final dev.riffcraft.api.AmpModel voicing;

    public AmpHeadBlock(Properties props) {
        this(props, dev.riffcraft.audio.dsp.AmpVoicing.BRIT);
    }

    public AmpHeadBlock(Properties props, dev.riffcraft.api.AmpModel voicing) {
        super(props);
        this.voicing = voicing;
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
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new AmpHeadBlockEntity(pos, state);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.isClientSide) ClientAccess.openAmpScreen(pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    // ---------- 插口：正面右下是乐器输入，背面是音箱输出 ----------
    @Override
    public Jack pickJack(BlockState state, BlockPos pos, Vec3 hit, CableType type) {
        return dev.riffcraft.signal.JackPicker.forAmp(type.speaker());
    }

    @Override
    public boolean hasJack(BlockState state, Jack jack) { return jack == Jack.IN || jack == Jack.SPEAKER_OUT; }

    @Override
    public Vec3 jackPosition(BlockState state, BlockPos pos, Jack jack) {
        return jack == Jack.SPEAKER_OUT ? JackHost.local(state, pos, 0.5, 3, 0.80) : JackHost.local(state, pos, 0.906, 1.5, 0.27);
    }

    /** 音箱类型（由注册时决定：英式箱头 BRIT、高增益箱头 HIGH_GAIN；附属模组可传自己的 AmpModel）。 */
    public dev.riffcraft.api.AmpModel model() { return voicing; }

    /** 是否二合一（自带喇叭）。 */
    public boolean isCombo() { return false; }

    @Override
    public SignalGraph.NodeKind nodeKind() { return SignalGraph.NodeKind.AMP; }
}
