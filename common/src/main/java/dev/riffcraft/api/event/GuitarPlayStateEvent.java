package dev.riffcraft.api.event;

import net.minecraft.world.entity.player.Player;

/**
 * 服务器收到玩家的演奏状态时触发（{@link RiffEvents#PLAY_STATE}，API v2，两个加载器通用）：
 * 开始/停止弹奏、电平变化（已限速，每人每秒最多 25 次）。
 * 例：成就、"演奏时附近的生物跳舞"、和其他模组联动（机械动力里按演奏电平驱动装置）。
 */
public class GuitarPlayStateEvent {
    private final Player player;
    private final boolean playing;
    private final int level;

    public GuitarPlayStateEvent(Player player, boolean playing, int level) {
        this.player = player;
        this.playing = playing;
        this.level = level;
    }

    public Player getEntity() { return player; }

    public boolean isPlaying() { return playing; }

    /** 0–15 的输入电平（拨弦响度）。 */
    public int getLevel() { return level; }
}
