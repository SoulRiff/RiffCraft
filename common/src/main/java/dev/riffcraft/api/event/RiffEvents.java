package dev.riffcraft.api.event;

/**
 * RiffCraft 的服务器事件（API v2 起，NeoForge / Fabric 通用；全部在服务器主线程同步触发，监听器抛异常只记日志）：
 * {@code RiffEvents.STRING_WEAR.register(e -> e.setAmount(e.getAmount() / 2));}
 */
public final class RiffEvents {
    private RiffEvents() {}

    /** 琴弦即将磨损：可取消、可改磨损量。 */
    public static final EventHolder<GuitarStringWearEvent> STRING_WEAR = new EventHolder<>();

    /** 服务器收到玩家的演奏状态。 */
    public static final EventHolder<GuitarPlayStateEvent> PLAY_STATE = new EventHolder<>();

    /** 录音台上一条新音轨保存成功（API v2，J2 新增）。 */
    public static final EventHolder<TrackRecordedEvent> TRACK_RECORDED = new EventHolder<>();

    /** 录音台上的歌开始 / 停止播放（API v2，J2 新增，定义见 {@link SongPlaybackEvent}）。 */
    public static final EventHolder<SongPlaybackEvent> SONG_PLAYBACK = new EventHolder<>();
}
