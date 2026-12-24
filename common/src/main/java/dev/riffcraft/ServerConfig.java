package dev.riffcraft;

import dev.riffcraft.config.RiffConfig;
import dev.riffcraft.config.RiffConfig.Value;
import dev.riffcraft.platform.Platform;

import java.nio.file.Path;

/** 服务器设置（config/riffcraft-server.json）。第一次访问时才读文件。 */
public final class ServerConfig {
    private static final RiffConfig CONFIG = new RiffConfig("riffcraft-server", () -> Platform.get().configDir());

    /** 是否转发玩家的实时演奏音频。 */
    public static final Value<Boolean> LIVE_AUDIO_ENABLED = CONFIG.bool("liveAudio", "enabled", true);
    /** 听得到别人演奏的距离（格），8～48：客户端的距离衰减在 48 格处归零，更远转发了也听不到（J1）。越界的值夹到范围内。 */
    public static final Value<Integer> LIVE_AUDIO_RANGE = CONFIG.intRange("liveAudio", "range", 48, 8, 48);
    /** 每个玩家每秒最多上传的音频字节数，超出的包被丢弃。 */
    public static final Value<Integer> LIVE_AUDIO_MAX_BPS = CONFIG.intRange("liveAudio", "maxBytesPerSecond", 16384, 8192, 65536);


    /** 每台录音台（每首歌）最多几条音轨。 */
    public static final Value<Integer> SONGS_MAX_TRACKS = CONFIG.intRange("songs", "maxTracks", dev.riffcraft.jam.song.SongLimits.DEFAULTS.maxTracks(),
            dev.riffcraft.jam.song.SongLimits.TRACKS_MIN, dev.riffcraft.jam.song.SongLimits.TRACKS_MAX);
    /** 每条音轨最长几秒。 */
    public static final Value<Integer> SONGS_MAX_TRACK_SECONDS = CONFIG.intRange("songs", "maxTrackSeconds", dev.riffcraft.jam.song.SongLimits.DEFAULTS.maxTrackSeconds(),
            dev.riffcraft.jam.song.SongLimits.SECONDS_MIN, dev.riffcraft.jam.song.SongLimits.SECONDS_MAX);
    /** 每首歌音频总字节上限（默认 4 MB）。 */
    public static final Value<Integer> SONGS_MAX_BYTES_PER_SONG = CONFIG.intRange("songs", "maxBytesPerSong", dev.riffcraft.jam.song.SongLimits.DEFAULTS.maxBytesPerSong(),
            dev.riffcraft.jam.song.SongLimits.BYTES_MIN, dev.riffcraft.jam.song.SongLimits.BYTES_MAX);
    /** 录音台被拆后，孤立的歌保留几天。 */
    public static final Value<Integer> SONGS_ORPHAN_DAYS = CONFIG.intRange("songs", "orphanDays", dev.riffcraft.jam.song.SongLimits.DEFAULTS.orphanDays(), 1, 365);

    /** 刻录机是否允许导入 .riffsong（关掉后导出照常，J3）。 */
    public static final Value<Boolean> DISCS_IMPORT_ENABLED = CONFIG.bool("discs", "importEnabled", true);
    /** 同一玩家两次导入之间的冷却秒数（从服务器接受导入请求时开始算，失败的尝试也算）。 */
    public static final Value<Integer> DISCS_IMPORT_COOLDOWN_SECONDS = CONFIG.intRange("discs", "importCooldownSeconds", 60, 0, 86400);
    /** 每个玩家每天（服务器本地日期）最多成功导入几张。 */
    public static final Value<Integer> DISCS_IMPORTS_PER_DAY = CONFIG.intRange("discs", "importsPerDay", 10, 1, 1000);

    private ServerConfig() {}

    public static void save() { CONFIG.save(); }

    /** 换个配置目录并重新读取（测试用）。 */
    public static void reloadFrom(Path dir) { CONFIG.reload(() -> dir); }
}
