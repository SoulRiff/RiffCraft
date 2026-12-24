package dev.riffcraft.jam.disc;

import net.minecraft.server.level.ServerPlayer;

/** 服务端收到刻录机 C2S 包后的去处（由 {@link DiscService} 实现并 install）。默认什么都不做。回调在服务器主线程。 */
public interface DiscServerSink {
    DiscServerSink NOOP = new DiscServerSink() {};

    default void onExportRequest(DiscPayloads.DiscExportRequest msg, ServerPlayer p) {}
    default void onLabelColor(DiscPayloads.DiscLabelColor msg, ServerPlayer p) {}
    default void onImportBegin(DiscPayloads.DiscImportBegin msg, ServerPlayer p) {}
    default void onImportChunk(DiscPayloads.DiscImportChunk msg, ServerPlayer p) {}

    static DiscServerSink current() { return Holder.sink; }

    static void install(DiscServerSink sink) { Holder.sink = sink == null ? NOOP : sink; }

    final class Holder {
        private Holder() {}
        static volatile DiscServerSink sink = NOOP;
    }
}
