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

    /**
     * 腿的摆动（像远程玩家一样）：远程玩家每 tick 在 aiStep 里按这一 tick 的水平位移调用
     * LivingEntity.calculateEntityAnimation(false)：update(min(距离 × 4, 1), 0.4)。投影不 tick，就在每帧检查游戏刻，
     * 新的一刻到了时按同一个式子推进（隔了几刻就按平均位移推进几次，最多 20 次）。
     * 一刻超过 1 格的位移是 loop 回到开头的瞬移，不算走路。
     */
    public static final class Walk {
        static final double TELEPORT = 1.0;
        private long lastTick = Long.MIN_VALUE;
        private double lx, lz;

        public void onFrame(long gameTime, double x, double z, net.minecraft.world.entity.WalkAnimationState walk) {
            if (lastTick == Long.MIN_VALUE || gameTime < lastTick) {
                lastTick = gameTime;
                lx = x;
                lz = z;
                return;
            }
            long n = gameTime - lastTick;
            if (n == 0) return;
            double d = Math.hypot(x - lx, z - lz) / n;
            float f = d > TELEPORT ? 0f : Math.min((float) d * 4f, 1f);
            for (long i = Math.min(n, 20); i > 0; i--) walk.update(f, 0.4f);
            lastTick = gameTime;
            lx = x;
            lz = z;
        }
    }
}
