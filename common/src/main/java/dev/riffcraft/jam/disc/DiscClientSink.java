package dev.riffcraft.jam.disc;

/** 客户端收到刻录机 S2C 包后的去处（客户端登录时 install {@link DiscDownloads} 的接线）。默认什么都不做。回调在客户端主线程。 */
public interface DiscClientSink {
    DiscClientSink NOOP = new DiscClientSink() {};

    default void onExportBegin(DiscPayloads.DiscExportBegin msg) {}
    default void onExportChunk(DiscPayloads.DiscExportChunk msg) {}
    default void onBurnerState(DiscPayloads.BurnerState msg) {}
    default void onImportResult(DiscPayloads.DiscImportResult msg) {}

    static DiscClientSink current() { return Holder.sink; }

    static void install(DiscClientSink sink) { Holder.sink = sink == null ? NOOP : sink; }

    final class Holder {
        private Holder() {}
        static volatile DiscClientSink sink = NOOP;
    }
}
