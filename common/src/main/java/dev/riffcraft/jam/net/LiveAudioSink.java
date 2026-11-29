package dev.riffcraft.jam.net;

/**
 * 客户端收到 {@link LiveAudioPayload.LiveAudioDown} 后的去处。默认什么都不做；
 * 真正的接收端（抖动缓冲 + 解码 + 空间化）在客户端初始化时用 {@link #install} 装上。纯接口，不碰任何客户端类。
 */
@FunctionalInterface
public interface LiveAudioSink {
    LiveAudioSink NOOP = p -> {};

    /** 在主线程调用；实现要尽快把帧交给自己的解码线程。 */
    void accept(LiveAudioPayload.LiveAudioDown packet);

    /** 当前接收端（可能被替换，所以每次都读）。 */
    static LiveAudioSink current() { return Holder.sink; }

    static void install(LiveAudioSink sink) { Holder.sink = sink == null ? NOOP : sink; }

    final class Holder {
        private Holder() {}
        static volatile LiveAudioSink sink = NOOP;
    }
}
