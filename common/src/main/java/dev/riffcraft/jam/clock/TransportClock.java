package dev.riffcraft.jam.clock;

import java.util.function.LongSupplier;

/**
 * 走带时钟：当前歌在 loop 里的位置（48 kHz 采样）。
 * <p>
 * 时刻来自 RemoteMix 总线的块服务器时刻（{@code RemoteMix.Bus::chunkServerNanos}）：那条时间线已经按样本数走、
 * 抗调用抖动、自己平滑地追漂移，所以这里不再调速，每块直接取那块时刻对应的位置——和节拍器用的是同一个值，
 * 两者逐样本对齐，两台客户端也都对着服务器时钟（见 SongPlaybackTest.twoDriftingClientsStayAligned）。
 * <p>
 * 线程：{@link #setSong} 在主线程；{@link #nextAudioSample} 只在一条音频线程，不分配、不加锁。
 */
public final class TransportClock {
    public static final int SAMPLE_RATE = 48_000;

    /** 一次 setSong 的快照（不可变，音频线程整体读取，不会读到一半）。 */
    private record Loop(long startedAtServerMs, long loopSamples) {}

    private final LongSupplier chunkServerNanos;
    private volatile Loop song;

    /** chunkServerNanos 返回当前这一块的服务器纳秒（如 RemoteMix.Bus::chunkServerNanos），零分配。 */
    public TransportClock(LongSupplier chunkServerNanos) {
        this.chunkServerNanos = chunkServerNanos;
    }

    /** 开始（或重新开始）一首歌：服务器单调毫秒的开始时刻、一个 loop 的采样数。 */
    public void setSong(long startedAtServerMs, long loopSamples) {
        if (loopSamples <= 0) throw new IllegalArgumentException("loopSamples must be > 0: " + loopSamples);
        song = new Loop(startedAtServerMs, loopSamples);
    }

    /** 服务器时刻 serverNowMs 时的 loop 位置，取模到 [0, loop)。没有歌时为 0。 */
    public long positionSamples(long serverNowMs) {
        Loop s = song;
        if (s == null) return 0;
        return Math.floorMod((serverNowMs - s.startedAtServerMs) * (SAMPLE_RATE / 1000), s.loopSamples);
    }

    /** 音频线程：这一块第一帧的 loop 位置，取模到 [0, loop)。没有歌时为 0。 */
    public long nextAudioPosition(int frames) {
        Loop s = song;
        if (s == null) return 0;
        return Math.floorMod(nextAudioSample(frames), s.loopSamples);
    }

    /**
     * 音频线程：这一块第一帧距开始时刻的采样数（不取模），开始时刻还没到时为负
     * （录音预备拍期间服务器把开始时刻定在将来，回放要等到 0 才出声）。没有歌时为 0。
     * frames 不影响结果（每块都按那块的时刻定位），保留给调用方对称使用。
     */
    public long nextAudioSample(int frames) {
        Loop s = song;
        if (s == null) return 0;
        long elapsedNanos = chunkServerNanos.getAsLong() - s.startedAtServerMs * 1_000_000L;
        return Math.floorDiv(elapsedNanos * 6, 125_000L);   // × 48000 / 10⁹
    }
}
