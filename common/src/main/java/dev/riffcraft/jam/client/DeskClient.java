package dev.riffcraft.jam.client;

import dev.riffcraft.jam.net.SongClientSink;
import dev.riffcraft.jam.net.SongPayloads;

/**
 * 客户端的录音台包去处（仅客户端；由 {@code ClientHooks} 在登录时 install、登出时清空）。
 * 目前只把状态记进 {@link DeskStates#CLIENT}；音轨下载（onDataBegin / onDataChunk）由后续任务接上。
 */
public final class DeskClient implements SongClientSink {
    public static final DeskClient INSTANCE = new DeskClient();

    private DeskClient() {}

    /** 本机单调毫秒（DeskStates 的时间基准）。 */
    public static long nowMs() { return System.nanoTime() / 1_000_000L; }

    public static void onLogin() {
        DeskStates.CLIENT.clear();
        SongClientSink.install(INSTANCE);
    }

    public static void onLogout() { DeskStates.CLIENT.clear(); }

    @Override public void onState(SongPayloads.SongState msg) { DeskStates.CLIENT.put(msg, nowMs()); }

    @Override public void onRemoved(SongPayloads.SongRemoved msg) { DeskStates.CLIENT.remove(msg.pos()); }
}
