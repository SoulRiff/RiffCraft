package dev.riffcraft.jam.song;

import dev.riffcraft.ServerConfig;

/** 歌的上限（来自服务器设置 songs.*）。每次取值都读最新设置，改完不用重启。 */
public record SongLimits(int maxTracks, int maxTrackSeconds, int maxBytesPerSong, int orphanDays) {
    public static final int MIN_BPM = 40, MAX_BPM = 240, MIN_BARS = 1, MAX_BARS = 32;

    public static SongLimits fromConfig() {
        return new SongLimits(ServerConfig.SONGS_MAX_TRACKS.get(), ServerConfig.SONGS_MAX_TRACK_SECONDS.get(),
                ServerConfig.SONGS_MAX_BYTES_PER_SONG.get(), ServerConfig.SONGS_ORPHAN_DAYS.get());
    }
}
