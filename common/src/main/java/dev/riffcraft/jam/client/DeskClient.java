package dev.riffcraft.jam.client;

import dev.riffcraft.jam.net.SongClientSink;
import dev.riffcraft.jam.net.SongPayloads;

/**
 * 客户端的录音台包去处（仅客户端；由 {@code ClientHooks} 在登录时 install、登出时清空）。
 * 状态记进 {@link DeskStates#CLIENT}；拆除和音轨下发包转给 {@link dev.riffcraft.jam.play.PlaybackClient}（回放与下载）。
 * <p>线程：两个加载器都在客户端主线程调用这些回调（Fabric 的 PlayPayloadHandler 在渲染线程执行；
 * NeoForge 的 NeoForgeNetwork 用 ctx.enqueueWork 转到主线程），所以 DeskStates 不用加锁。
 */
public final class DeskClient implements SongClientSink {
    public static final DeskClient INSTANCE = new DeskClient();

    private DeskClient() {}

    /** 本机单调毫秒（DeskStates 的时间基准）。 */
    public static long nowMs() { return System.nanoTime() / 1_000_000L; }

    public static void onLogin() {
        DeskStates.CLIENT.clear();
        PlayerOffsetsClient.clear();
        SongClientSink.install(INSTANCE);
    }

    public static void onLogout() {
        DeskStates.CLIENT.clear();
        PlayerOffsetsClient.clear();
    }

    /** 客户端每 tick：换世界时清空、定期清理过期状态。 */
    public static void onTick() {
        DeskStates.CLIENT.tick(nowMs(), net.minecraft.client.Minecraft.getInstance().level);
    }

    @Override public void onState(SongPayloads.SongState msg) {
        onTick();          // 先处理换世界，免得同一帧里刚存进去的新维度状态被下一个 tick 当成旧的清掉
        DeskStates.CLIENT.put(msg, nowMs());
    }

    @Override public void onArmState(SongPayloads.ArmState msg) { dev.riffcraft.jam.record.ArmClient.onArmState(msg); }

    @Override public void onPlayerOffsets(SongPayloads.PlayerOffsets msg) { PlayerOffsetsClient.put(msg); }

    @Override public void onRemoved(SongPayloads.SongRemoved msg) {
        DeskStates.CLIENT.remove(msg.pos());
        PlayerOffsetsClient.remove(msg.pos());
        dev.riffcraft.jam.play.PlaybackClient.onRemoved(msg);
    }

    @Override public void onDataBegin(SongPayloads.TrackDataBegin msg) { dev.riffcraft.jam.play.PlaybackClient.onDataBegin(msg); }

    @Override public void onDataChunk(SongPayloads.TrackDataChunk msg) { dev.riffcraft.jam.play.PlaybackClient.onDataChunk(msg); }
}
