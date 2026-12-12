package dev.riffcraft.jam.clock;

import java.util.function.LongSupplier;

/**
 * 走带时钟：当前歌在 loop 里的位置（48 kHz 采样）。
 * <p>
 * 位置来自"服务器开始时刻 + {@link ClockSync} 算出的服务器当前时刻"。音频线程用 {@link #nextAudioPosition}
 * 按块推进本机位置，每块和期望位置比较：本机声卡时钟比服务器快或慢时，把推进速率在 ±0.5% 内微调去追
 * （误差到 480 样本 = 10 ms 时用满 0.5%，小于它时按比例，这样两台反向漂移的客户端也能保持在 10 ms 内）；
 * 差超过 1 秒视为暂停或重新开始，直接跳。
 * <p>
 * <b>跟随共享时钟</b>（{@link #TransportClock(LongSupplier)}，录音台回放用）：时刻来自 RemoteMix 总线的块服务器时刻，
 * 那条时间线已经按样本数走、抗抖动、自己追漂移，所以这里不再调速，每块直接取那块时刻对应的位置——
 * 和节拍器用的是同一个值，两者逐样本对齐。
 * <p>
 * 线程：{@link #setSong} 在主线程；{@link #nextAudioPosition} 只在一条音频线程，不分配、不加锁。
 */
public final class TransportClock {
    public static final int SAMPLE_RATE = 48_000;
    /** 误差达到这么多样本（10 ms）时用满最大调速。 */
    static final long CATCH_UP_SAMPLES = 480;
    static final double MAX_RATE_DEVIATION = 0.005;
    /** 误差超过这么多样本（1 秒）直接跳。 */
    static final long JUMP_SAMPLES = SAMPLE_RATE;

    /** 一次 setSong 的快照（不可变，音频线程整体读取，不会读到一半）。 */
    private record Loop(long startedAtServerMs, long loopSamples) {}

    private final LongSupplier serverNowNanos;
    /** true = 时刻来自已经平滑的共享时钟，直接跟随、不调速。 */
    private final boolean shared;
    private volatile Loop song;

    // 以下只在音频线程
    private Loop playing;
    private long pos;        // 不取模的本机位置（采样）
    private double carry;    // 速率微调留下的小数部分

    /** 自己读时钟、自己调速：每块读一次"本机纳秒 → 服务器纳秒"。 */
    public TransportClock(ClockSync sync, LongSupplier nanoClock) {
        this.serverNowNanos = () -> sync.serverNowNanos(nanoClock.getAsLong());
        this.shared = false;
    }

    /** 跟随共享时钟：sharedServerNanos 返回当前这一块的服务器纳秒（如 RemoteMix.Bus::chunkServerNanos），零分配。 */
    public TransportClock(LongSupplier sharedServerNanos) {
        this.serverNowNanos = sharedServerNanos;
        this.shared = true;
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

    /**
     * 音频线程：返回这一块第一帧的 loop 位置，并把本机位置推进约 frames（±0.5%）。没有歌时为 0。
     * 调用方应先看 {@code sync.synced()}：没同步前偏移是 0，位置没有意义（同步后第一块会直接跳到正确位置）。
     */
    public long nextAudioPosition(int frames) {
        Loop s = song;
        if (s == null) return 0;
        return Math.floorMod(nextAudioSample(frames), s.loopSamples);
    }

    /**
     * 同 {@link #nextAudioPosition}，但不取模：返回距开始时刻的采样数，开始时刻还没到时为负
     * （录音预备拍期间服务器把开始时刻定在将来，回放要等到 0 才出声）。没有歌时为 0。
     */
    public long nextAudioSample(int frames) {
        Loop s = song;
        if (s == null) return 0;
        long elapsedNanos = serverNowNanos.getAsLong() - s.startedAtServerMs * 1_000_000L;
        long expected = Math.floorDiv(elapsedNanos * 6, 125_000L);   // × 48000 / 10⁹
        // 按值比较：服务器重发同一首歌（开始时刻和长度都没变）不算重新开始
        boolean sameSong = playing != null && playing.startedAtServerMs == s.startedAtServerMs
                && playing.loopSamples == s.loopSamples;
        if (shared || !sameSong || Math.abs(expected - pos) > JUMP_SAMPLES) {
            playing = s;
            pos = expected;
            carry = 0;
        }
        long out = pos;
        if (shared) {   // 共享时间线已经平滑并追过漂移：直接跟随
            pos += frames;
            return out;
        }

        double dev = (double) (expected - pos) / CATCH_UP_SAMPLES * MAX_RATE_DEVIATION;
        dev = Math.max(-MAX_RATE_DEVIATION, Math.min(MAX_RATE_DEVIATION, dev));
        // 整数推进量也夹在 frames × [0.995, 1.005] 内，小数部分留到下一块
        double want = carry + frames * (1 + dev);
        long minStep = (long) Math.ceil(frames * (1 - MAX_RATE_DEVIATION));
        long maxStep = (long) Math.floor(frames * (1 + MAX_RATE_DEVIATION));
        long step = Math.max(minStep, Math.min(maxStep, (long) Math.floor(want)));
        carry = Math.max(-1, Math.min(1, want - step));
        pos += step;
        return out;
    }
}
