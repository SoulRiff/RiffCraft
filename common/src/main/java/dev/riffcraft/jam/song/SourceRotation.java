package dev.riffcraft.jam.song;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * 录音台 → 唱机的朝向差：投影乐队按"录音时相对录音台的布局"绕唱机转过来。
 * 角度按 Minecraft 的 yaw 方向（南 = 0、西 = 90、北 = 180、东 = 270），只用 0 / 90 / 180 / 270。
 * 例：朝北录音台前（−Z）的乐手 (0,0,−2)、面朝南（yaw 0），放进朝东的唱机（差 90）后在 (2,0,0)、面朝西（yaw 90）。
 */
public final class SourceRotation {
    private SourceRotation() {}

    /** 唱机朝向相对录音台朝向转了多少度，0..359。 */
    public static int yawDelta(Direction deskFacing, Direction playerFacing) {
        return Math.floorMod(Math.round(playerFacing.toYRot() - deskFacing.toYRot()), 360);
    }

    /** 绕 Y 轴转 deg 度：x′ = x·cos − z·sin，z′ = x·sin + z·cos。90 的整数倍用精确值，免得出现 1e-16 的尾巴。 */
    public static Vec3 rotate(Vec3 v, int deg) {
        double cos, sin;
        switch (Math.floorMod(deg, 360)) {
            case 0 -> { cos = 1; sin = 0; }
            case 90 -> { cos = 0; sin = 1; }
            case 180 -> { cos = -1; sin = 0; }
            case 270 -> { cos = 0; sin = -1; }
            default -> {
                double r = Math.toRadians(deg);
                cos = Math.cos(r);
                sin = Math.sin(r);
            }
        }
        return new Vec3(v.x * cos - v.z * sin, v.y, v.x * sin + v.z * cos);
    }

    /** 朝向加上转角（不折回 −180..180：调用方按需要自己折）。 */
    public static float rotateYaw(float yaw, int deg) {
        return yaw + deg;
    }

    /** 转一帧时间线：偏移、头部 yaw、身体 yaw 跟着转，pitch 不变。 */
    public static TimelineFrame rotate(TimelineFrame f, int deg) {
        return new TimelineFrame(f.samplePos(), f.playing(), f.level(), f.strumPhase(), rotateYaw(f.yaw(), deg), f.pitch(),
                rotateYaw(f.bodyYaw(), deg), rotate(f.offset(), deg));
    }
}
