package dev.riffcraft.client.render;

import dev.riffcraft.jam.play.SongPlayback.ProjectionState;

/**
 * 投影这一帧的姿势（纯数据）：脚下的世界坐标、头（视角）朝向、身体朝向、俯仰，以及交给扫弦动画的演奏状态和电平（0～15，
 * 和真人玩家经 PlayState 转发的电平同一刻度）。由 {@link dev.riffcraft.jam.play.SongPlayback#projections} 的状态直接映射，已经按"听到的时刻"取过帧。
 */
public record ProjectionPose(double x, double y, double z, float headYaw, float bodyYaw, float pitch,
                             boolean playing, int level) {

    public static ProjectionPose of(ProjectionState s) {
        var f = s.frame();
        var p = s.worldPos();
        return new ProjectionPose(p.x, p.y, p.z, f.yaw(), f.bodyYaw(), f.pitch(), f.playing(),
                Math.max(0, Math.min(15, (int) f.level())));
    }
}
