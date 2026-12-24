package dev.riffcraft.jam.song;

import dev.riffcraft.ServerConfig;

/** 歌的上限（来自服务器设置 songs.*）。每次取值都读最新设置，改完不用重启。 */
public record SongLimits(int maxTracks, int maxTrackSeconds, int maxBytesPerSong, int orphanDays) {
    public static final int MIN_BPM = 40, MAX_BPM = 240, MIN_BARS = 1, MAX_BARS = 32;

    /** 服务器设置各项的允许范围（ServerConfig 和 SongState 的解码共用）。 */
    public static final int TRACKS_MIN = 1, TRACKS_MAX = 32, SECONDS_MIN = 5, SECONDS_MAX = 600,
            BYTES_MIN = 65536, BYTES_MAX = 67108864;

    /** 服务器设置的默认值（ServerConfig 用它们做缺省；SongState 没带上限时也用它们）。 */
    public static final SongLimits DEFAULTS = new SongLimits(8, 60, 4194304, 7);

    /**
     * 这首歌现在还能不能再录一条（只看上限，不看权限、录音状态、玩家位置）。返回 null 表示能，否则是原因。
     * 服务器的 SongService 和客户端面板的录音键用同一个判断。
     */
    public String recordProblem(Song s) {
        if (s.tracks().size() >= maxTracks) return "track limit";
        if (s.loopSamples() > (long) maxTrackSeconds * Song.SAMPLE_RATE) return "loop longer than maxTrackSeconds";
        if (s.totalBytes() >= maxBytesPerSong) return "song size limit";
        return null;
    }

    public static SongLimits fromConfig() {
        return new SongLimits(ServerConfig.SONGS_MAX_TRACKS.get(), ServerConfig.SONGS_MAX_TRACK_SECONDS.get(),
                ServerConfig.SONGS_MAX_BYTES_PER_SONG.get(), ServerConfig.SONGS_ORPHAN_DAYS.get());
    }
}
