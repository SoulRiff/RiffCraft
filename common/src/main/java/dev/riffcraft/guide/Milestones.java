package dev.riffcraft.guide;

import net.minecraft.server.level.ServerPlayer;

/** 新手指南里程碑的发放入口和 id 常量。 */
public final class Milestones {
    private Milestones() {}

    public static final String FIRST_NOTE = "first_note";
    public static final String AMP_CONNECTED = "amp_connected";
    public static final String PEDAL_IN_CHAIN = "pedal_in_chain";
    public static final String TRACK_RECORDED = "track_recorded";
    public static final String DISC_BURNED = "disc_burned";
    public static final String DISC_PLAYED = "disc_played";
    public static final String BAND_MEMBER = "band_member";
    /** 第一次被服务器接受有效的录音台接入声明（服务端发放，不在客户端上报的允许列表里）。 */
    public static final String DESK_CONNECTED = "desk_connected";

    /** 服务端唯一的客户端上报闸门。 */
    public static final MilestoneGate GATE = new MilestoneGate();

    /** 第一声：正在演奏、电平大于 0，且手持吉他（服务端规则）。 */
    public static boolean firstNote(boolean playing, int level, boolean holdingGuitar) {
        return playing && level > 0 && holdingGuitar;
    }

    /** 发放里程碑。触发器还没注册（单元测试）或玩家为空时什么都不做。 */
    public static void grant(ServerPlayer p, String id) {
        if (p == null) return;
        MilestoneTrigger trigger;
        try {
            trigger = GuideTriggers.MILESTONE.get();   // 未注册时抛异常（NeoForge 惰性注册 / 无平台的测试）
        } catch (RuntimeException | LinkageError e) {
            return;
        }
        trigger.trigger(p, id);
    }
}
