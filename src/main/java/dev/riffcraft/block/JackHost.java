package dev.riffcraft.block;

import dev.riffcraft.signal.CableType;
import dev.riffcraft.signal.Jack;
import dev.riffcraft.signal.SignalGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** 有插口的方块：效果器、效果器板、箱头、箱体、无线接收器。 */
public interface JackHost {
    /** 用某种线点击了方块上的 hit（世界坐标）位置，选中哪个插口；没有合适的返回 null。 */
    @Nullable Jack pickJack(BlockState state, BlockPos pos, Vec3 hit, CableType type);

    boolean hasJack(BlockState state, Jack jack);

    /** 插口在世界中的位置（画线用）。 */
    Vec3 jackPosition(BlockState state, BlockPos pos, Jack jack);

    SignalGraph.NodeKind nodeKind();

    /** 多格方块（效果器板）的主块位置；线和信号都记在主块上。 */
    default BlockPos masterPos(BlockState state, BlockPos pos) { return pos; }

    /** 朝北模型坐标（x、z 0～1，y 像素 0～16）→ 世界坐标。 */
    static Vec3 local(BlockState state, BlockPos pos, double lx, double ly, double lz) {
        double[] w = Shapes.toWorld(state.getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING), lx, lz);
        return new Vec3(pos.getX() + w[0], pos.getY() + ly / 16.0, pos.getZ() + w[1]);
    }

    /** 点击位置 → 从玩家（站在正面）看过去的左右位置，0 = 左、1 = 右。 */
    static double viewerX(BlockState state, BlockPos pos, Vec3 hit) {
        double[] l = Shapes.toLocal(state.getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING),
                hit.x - pos.getX(), hit.z - pos.getZ());
        return 1 - l[0];   // 朝北模型：站在正面看，左手边是模型 +x
    }
}
