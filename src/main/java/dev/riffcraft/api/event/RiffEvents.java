package dev.riffcraft.api.event;

/**
 * RiffCraft 的服务器事件（API v2，NeoForge / Fabric 通用）：
 * {@code RiffEvents.STRING_WEAR.register(e -> e.setAmount(e.getAmount() / 2));}
 */
public final class RiffEvents {
    private RiffEvents() {}

    /** 琴弦即将磨损：可取消、可改磨损量。 */
    public static final EventHolder<GuitarStringWearEvent> STRING_WEAR = new EventHolder<>();

    /** 服务器收到玩家的演奏状态。 */
    public static final EventHolder<GuitarPlayStateEvent> PLAY_STATE = new EventHolder<>();
}
