package dev.riffcraft.jam.net;

import net.minecraft.server.level.ServerPlayer;

/**
 * 服务端收到歌相关 C2S 包后的去处（由 SongService 实现并 install）。默认什么都不做。
 * 和 {@link LiveAudioSink} 一个路数：纯接口，网络层不依赖业务实现。回调在服务器主线程。
 */
public interface SongServerSink {
    SongServerSink NOOP = new SongServerSink() {};

    default void onCommand(SongPayloads.SongCommand msg, ServerPlayer p) {}
    default void onUploadBegin(SongPayloads.TrackUploadBegin msg, ServerPlayer p) {}
    default void onUploadChunk(SongPayloads.TrackUploadChunk msg, ServerPlayer p) {}
    default void onTrackRequest(SongPayloads.TrackRequest msg, ServerPlayer p) {}
    default void onDeskLink(SongPayloads.DeskLink msg, ServerPlayer p) {}
    default void onMoveProjection(SongPayloads.MoveProjection msg, ServerPlayer p) {}
    default void onEjectDisc(SongPayloads.EjectDisc msg, ServerPlayer p) {}

    static SongServerSink current() { return Holder.sink; }

    static void install(SongServerSink sink) { Holder.sink = sink == null ? NOOP : sink; }

    final class Holder {
        private Holder() {}
        static volatile SongServerSink sink = NOOP;
    }
}
