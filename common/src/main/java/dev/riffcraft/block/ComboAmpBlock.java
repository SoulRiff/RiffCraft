package dev.riffcraft.block;

import com.mojang.serialization.MapCodec;
import dev.riffcraft.audio.dsp.AmpVoicing;
import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;

/** 二合一音箱：箱头 + 自带喇叭，复用箱头的方块实体、旋钮界面和插口（信号图里同样是 AMP 节点）。 */
public class ComboAmpBlock extends AmpHeadBlock {
    public static final MapCodec<ComboAmpBlock> CODEC = simpleCodec(p -> new ComboAmpBlock(p, AmpVoicing.CLEAN_US));
    private static final Map<Direction, VoxelShape> SHAPES = Shapes.horizontal(
            new double[]{0, 0, 4.5, 16, 13, 11.5},
            new double[]{5.5, 13, 7.5, 10.5, 14, 8.5});

    private final dev.riffcraft.api.AmpModel voicing;

    public ComboAmpBlock(Properties props, dev.riffcraft.api.AmpModel voicing) {
        super(props, voicing);
        this.voicing = voicing;
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }


    @Override
    public boolean isCombo() { return true; }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return SHAPES.get(state.getValue(FACING));
    }

    // 插口：面板左端的乐器输入，背面的外接音箱输出
    // 插口与模型一致（朝北模型 x 大 = 观众左）：美式在正面面板左端，A 类在顶部面板左端
    @Override
    public Vec3 jackPosition(BlockState state, BlockPos pos, Jack jack) {
        if (jack == Jack.SPEAKER_OUT) return JackHost.local(state, pos, 0.5, 5, 0.72);
        return voicing == AmpVoicing.CHIME ? JackHost.local(state, pos, 0.92, 13.5, 0.61)
                : JackHost.local(state, pos, 0.92, 10.5, 0.27);
    }
}
