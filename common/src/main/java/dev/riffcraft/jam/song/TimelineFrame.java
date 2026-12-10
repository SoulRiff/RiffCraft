package dev.riffcraft.jam.song;

import net.minecraft.world.phys.Vec3;

/**
 * 状态时间线的一帧（20 Hz 采样）：samplePos 为相对音轨起点的采样位置。
 * 角度单位为度；offset 为相对录制者基准位置的偏移。
 */
public record TimelineFrame(int samplePos, boolean playing, byte level, float strumPhase,
                            float yaw, float pitch, float bodyYaw, Vec3 offset) {
}
