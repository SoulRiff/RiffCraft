package dev.riffcraft.jam.clock;

import java.util.function.LongSupplier;

/**
 * 走带时钟：当前歌在 loop 里的位置（48 kHz 采样）。
 * <p>
 * 位置来自"服务器开始时刻 + {@link ClockSync} 算出的服务器当前时刻"。音频线程用 {@link #nextAudioPosition}
 * 按块推进本机位置，每块和期望位置比较：本机声卡时钟比服务器快或慢时，把推进速率在 ±0.5% 内微调去追
 * （误差到 480 样本 = 10 ms 时用满 0.5%，小于它时按比例，这样两台反向漂移的客户端也能保持在 10 ms 内）；
 * 差超过 1 秒视为暂停或重新开始，直接跳。输出线程一口气连混的几块里只有第一块参与比较（见 nextAudioSample）。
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
    /** 半个采样的纳秒数（判断"一串连混的块"用）。 */
    private static final double HALF_SAMPLE_NANOS = 1e9 / SAMPLE_RATE / 2;

    /** 一次 setSong 的快照（不可变，音频线程整体读取，不会读到一半）。 */
    private record Loop(long startedAtServerMs, long loopSamples) {}

    private final ClockSync sync;
    private final LongSupplier nanoClock;
    private volatile Loop song;

    // 以下只在音频线程
    private Loop playing;
    private long pos;        // 不取模的本机位置（采样）
    private double carry;    // 速率微调留下的小数部分
    private double dev;      // 当前的速率偏差
    private long lastReadNanos = Long.MIN_VALUE / 2;
    private int lastFrames;

    public TransportClock(ClockSync sync, LongSupplier nanoClock) {
        this.sync = sync;
        this.nanoClock = nanoClock;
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
        long nowNanos = nanoClock.getAsLong();
        long elapsedNanos = sync.serverNowNanos(nowNanos) - s.startedAtServerMs * 1_000_000L;
        long expected = Math.floorDiv(elapsedNanos * 6, 125_000L);   // × 48000 / 10⁹
        // 按值比较：服务器重发同一首歌（开始时刻和长度都没变）不算重新开始
        boolean sameSong = playing != null && playing.startedAtServerMs == s.startedAtServerMs
                && playing.loopSamples == s.loopSamples;
        if (!sameSong || Math.abs(expected - pos) > JUMP_SAMPLES) {
            playing = s;
            pos = expected;
            carry = 0;
            dev = 0;
        }
        long out = pos;

        // 输出线程常常一口气连混几块（OpenAL 一次回收几块、WASAPI 一次要几块）：同一时刻混的后几块位置本来就
        // 超前于"此刻"，拿它们和时钟比会把位置系统性地往回拉（和节拍器的锚定不一致）。所以只有离上一块已经过了
        // 上一块一半时长的块（一串的第一块）才更新调速，一串里的后几块沿用上一次的速率。
        boolean fresh = nowNanos - lastReadNanos >= lastFrames * HALF_SAMPLE_NANOS;
        lastReadNanos = nowNanos;
        lastFrames = frames;
        if (fresh) {
            dev = (double) (expected - pos) / CATCH_UP_SAMPLES * MAX_RATE_DEVIATION;
            dev = Math.max(-MAX_RATE_DEVIATION, Math.min(MAX_RATE_DEVIATION, dev));
        }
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
