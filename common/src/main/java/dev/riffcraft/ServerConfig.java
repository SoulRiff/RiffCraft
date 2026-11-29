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

    private ServerConfig() {}

    public static void save() { CONFIG.save(); }

    /** 换个配置目录并重新读取（测试用）。 */
    public static void reloadFrom(Path dir) { CONFIG.reload(() -> dir); }
}
