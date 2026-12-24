package dev.riffcraft.jam.client;

import net.minecraft.world.phys.Vec3;

/**
 * 录音台回放走监听音箱时的路由（不可变快照）：一路声源同时从左右两只音箱出声，各乘自己的增益。
 * 主线程算好整体替换（volatile 引用），音频线程每块只读一次，零分配。
 * <p>left / right = 音箱方块中心（世界坐标）；gainL / gainR = 按投影在主机"右"轴上的位置做的等功率声像；
 * unattenuated = 不按距离衰减（录音者本人站在这台主机前弹琴时，伴奏不随他走远变小）。
 */
public record SpeakerRoute(Vec3 left, Vec3 right, float gainL, float gainR, boolean unattenuated) {
    /** 侧向偏移到多远算全偏到一边（格）。 */
    public static final double FULL_PAN_AT = 4.0;

    /**
     * lateral = 投影脚下相对主机中心在主机"右"轴上的分量（左负右正，见 SpeakerPairing.lateral）。
     * p = clamp(lateral / 4, −1, 1)；gL = cos((p+1)·π/4)，gR = sin((p+1)·π/4)。
     */
    public static SpeakerRoute of(Vec3 left, Vec3 right, double lateral, boolean unattenuated) {
        double p = Math.max(-1.0, Math.min(1.0, lateral / FULL_PAN_AT));
        double a = (p + 1.0) * Math.PI / 4.0;
        return new SpeakerRoute(left, right, (float) Math.cos(a), (float) Math.sin(a), unattenuated);
    }
}
