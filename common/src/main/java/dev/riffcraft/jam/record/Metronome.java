package dev.riffcraft.jam.record;

import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.song.Song;
import net.minecraft.world.phys.Vec3;

import java.util.function.LongSupplier;

/**
 * 录音节拍器：预备拍那一小节总是响，录音那一轮只在歌的节拍器开关打开时响。每小节第 1 拍 1.5 kHz、其余 1 kHz，
 * 每个咔嗒约 15 ms、快速衰减、峰值约 −12 dBFS。
 * <p>走播放混音（{@link RemoteMix}）的本机声源：只有录音者自己听得到，不衰减、不乘"其他玩家音量"，也不进 AudioTap，
 * 所以录不进音轨。两种咔嗒在类加载时预先渲染好，音频线程只做拷贝（零分配、无锁）。
 * <p>位置：第一次 read 时按服务器时钟（{@code serverNowNanos}）定下"当前块对应的录音位置"，之后按样本数往前走；
 * 和时钟差超过 {@link #RESYNC_SAMPLES}（输出设备卡顿或重开）才重新对齐。
 */
public final class Metronome implements RemoteMix.MixSource {
    public static final int RATE = Song.SAMPLE_RATE;
    /** 咔嗒长度：15 ms。 */
    public static final int CLICK_SAMPLES = 720;
    /** 峰值约 −12 dBFS。 */
    public static final float LEVEL = (float) Math.pow(10, -12 / 20.0);
    public static final double ACCENT_HZ = 1500, BEAT_HZ = 1000;
    /** 衰减时间常数 3 ms：15 ms 处约剩 e⁻⁵。 */
    private static final double DECAY_SAMPLES = 144;
    /** 结尾 1 ms 线性淡出到 0，避免截断的台阶。 */
    private static final int FADE_SAMPLES = 48;
    static final float[] ACCENT = click(ACCENT_HZ), BEAT = click(BEAT_HZ);
    /** 位置和时钟差超过 100 ms 才重新对齐（启动时输出线程会一口气多渲染几块，不能每块都对时钟）。 */
    static final long RESYNC_SAMPLES = RATE / 10;

    /**
     * 一次录音的节拍安排（不可变）。位置单位：相对录音起点的样本，第 k 拍在 round(k × beatSamples)；
     * 响 [firstBeat, endBeat) 这些拍（firstBeat = −4：预备拍那一小节）。
     */
    public record Schedule(long startServerMs, double beatSamples, int firstBeat, int endBeat) {
        public static Schedule of(Song song, long recordStartServerMs) {
            return new Schedule(recordStartServerMs, 60.0 * RATE / song.bpm(), -4, song.metronome() ? song.bars() * 4 : 0);
        }

        long beatStart(int k) { return Math.round(k * beatSamples); }

        /** 最后一个咔嗒结束的位置。 */
        long endSample() { return beatStart(endBeat - 1) + CLICK_SAMPLES; }
    }

    private final LongSupplier serverNowNanos;
    private volatile Schedule schedule;
    // ---- 只在音频线程里用
    private Schedule anchored;
    private long pos;

    /** serverNowNanos：此刻的服务器纳秒（音频线程调用，必须零分配、无锁，如 ClockSync.serverNowNanos(System.nanoTime())）。 */
    public Metronome(LongSupplier serverNowNanos) { this.serverNowNanos = serverNowNanos; }

    /** 主线程：开始按 s 打拍。 */
    public void start(Schedule s) { schedule = s; }

    /** 主线程：停。 */
    public void stop() { schedule = null; }

    public boolean running() { return schedule != null; }

    /** 主线程：全部咔嗒都已经过去（可以从混音里拿掉了）。没在打拍也算。 */
    public boolean finished(long serverNowMs) {
        Schedule s = schedule;
        return s == null || (serverNowMs - s.startServerMs()) * RATE / 1000 > s.endSample();
    }

    @Override public boolean local() { return true; }

    @Override public Vec3 position() { return null; }

    @Override
    public boolean read(float[] block, int frames) {
        Schedule s = schedule;
        if (s == null) { anchored = null; return false; }
        long clock = Math.round((serverNowNanos.getAsLong() - s.startServerMs() * 1_000_000.0) * RATE / 1e9);
        if (s != anchored || Math.abs(clock - pos) > RESYNC_SAMPLES) {
            anchored = s;
            pos = clock;
        }
        boolean any = render(s, pos, block, frames);
        pos += frames;
        return any;
    }

    /** 纯函数：把 [pos, pos+frames)（相对录音起点的样本）里的咔嗒写进 out（覆盖）。返回这一块里有没有咔嗒。零分配。 */
    public static boolean render(Schedule s, long pos, float[] out, int frames) {
        java.util.Arrays.fill(out, 0, frames, 0f);
        long end = pos + frames;
        int k = (int) Math.max(s.firstBeat(), Math.floor((pos - CLICK_SAMPLES) / s.beatSamples()));
        boolean any = false;
        for (; k < s.endBeat(); k++) {
            long b = s.beatStart(k);
            if (b >= end) break;
            if (b + CLICK_SAMPLES <= pos) continue;
            float[] c = Math.floorMod(k, 4) == 0 ? ACCENT : BEAT;
            int from = (int) Math.max(0, pos - b);
            int to = (int) Math.min(CLICK_SAMPLES, end - b);
            for (int i = from; i < to; i++) out[(int) (b + i - pos)] = c[i];
            any = true;
        }
        return any;
    }

    /** 预渲染一个咔嗒：正弦 × 指数衰减，结尾 1 ms 淡出到 0。 */
    static float[] click(double hz) {
        float[] c = new float[CLICK_SAMPLES];
        for (int i = 0; i < CLICK_SAMPLES; i++) {
            double env = Math.exp(-i / DECAY_SAMPLES);
            int tail = CLICK_SAMPLES - i;
            if (tail < FADE_SAMPLES) env *= (double) tail / FADE_SAMPLES;
            c[i] = (float) (LEVEL * env * Math.sin(2 * Math.PI * hz * i / RATE));
        }
        return c;
    }
}
