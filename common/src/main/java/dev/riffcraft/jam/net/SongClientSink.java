package dev.riffcraft.jam.net;

/** 客户端收到歌相关 S2C 包后的去处（由客户端初始化时 install）。默认什么都不做。回调在客户端主线程。 */
public interface SongClientSink {
    SongClientSink NOOP = new SongClientSink() {};

    default void onState(SongPayloads.SongState msg) {}
    default void onRemoved(SongPayloads.SongRemoved msg) {}
    default void onDataBegin(SongPayloads.TrackDataBegin msg) {}
    default void onDataChunk(SongPayloads.TrackDataChunk msg) {}
    default void onArmState(SongPayloads.ArmState msg) {}
    default void onPlayerOffsets(SongPayloads.PlayerOffsets msg) {}

    static SongClientSink current() { return Holder.sink; }

    static void install(SongClientSink sink) { Holder.sink = sink == null ? NOOP : sink; }

    final class Holder {
        private Holder() {}
        static volatile SongClientSink sink = NOOP;
    }
}
