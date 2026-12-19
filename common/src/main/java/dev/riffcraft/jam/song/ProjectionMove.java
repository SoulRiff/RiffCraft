package dev.riffcraft.jam.song;

import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * 录音台面板的"调整投影站位"（纯逻辑）：一步挪半格、转 15°，偏移不能超过 {@link SongService#MAX_OFFSET}。
 * <p>按钮是一张以录音台为参照的俯视小地图：台面朝向的那边在上。→ 是录音台自己的右手边，↑ 是台面朝向的方向。
 * 轨道里存的偏移是世界坐标轴下的（录音时录音者位置 − 录音台底面中心），所以按录音台朝向把"台面坐标"的一步转成世界坐标：
 * 先按朝北的台面算（→ = +X、↑ = −Z），再按 {@link SourceRotation#yawDelta} 转到实际朝向。
 */
public final class ProjectionMove {
    private ProjectionMove() {}

    /** 一步的距离（格）和转角（度）。 */
    public static final double STEP = 0.5;
    public static final int YAW_STEP = 15;

    /**
     * dx、dz：台面坐标的半格步数（−1 / 0 / 1；dx = +1 是台面的右边，dz = −1 是台面的前方）；dyaw：15° 步数（+1 = 顺时针，俯视）。
     * 越过 MAX_OFFSET 返回 empty（拒绝）。
     */
    public static Optional<TrackMeta> apply(TrackMeta t, int dx, int dz, int dyaw, Direction deskFacing) {
        if (Math.abs(dx) > 1 || Math.abs(dz) > 1 || Math.abs(dyaw) > 1) return Optional.empty();
        Vec3 local = new Vec3(dx * STEP, 0, dz * STEP);
        Vec3 world = SourceRotation.rotate(local, SourceRotation.yawDelta(Direction.NORTH, deskFacing));
        Vec3 next = t.offset().add(world);
        if (next.length() > SongService.MAX_OFFSET) return Optional.empty();
        float yaw = Mth.wrapDegrees(t.yaw() + dyaw * YAW_STEP);
        return Optional.of(t.withOffset(next, yaw));
    }
}
