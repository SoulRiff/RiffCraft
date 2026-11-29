package dev.riffcraft.jam.client;

/**
 * 当前服务器对实时音频的设置（来自 {@link dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioConfig}，主线程写）。
 * 纯逻辑、不碰客户端类。没收到过（0.1.0 服务器）就是"关"，登出时清掉。
 */
public final class ServerLiveAudio {
    private ServerLiveAudio() {}

    private static volatile boolean enabled;
    private static volatile int range;

    public static void update(boolean on, int r) {
        range = r;
        enabled = on;
    }

    public static boolean enabled() { return enabled; }

    /** 服务器的转发距离（格）；没收到时为 0。 */
    public static int range() { return range; }

    public static void reset() {
        enabled = false;
        range = 0;
    }
}
