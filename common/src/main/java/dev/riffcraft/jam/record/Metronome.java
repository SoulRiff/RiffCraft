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
 * <p>对齐（含重新对齐）时顺手记下总线上"这一块到出声的真实提前量"（输出线程在混音前写的），
 * 这就是录音者听到咔嗒比它的渲染时刻晚多少（{@link #clickToEarMs}），录音补偿用它，而不是设备的稳态估计
 * （冷启动一口气排满时，第一块只晚设备延迟，稳态估计会多算一整个队列）。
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

    /**
     * 跟随总线共享时钟时的重新对齐门限：2 个样本（只容取整误差）。共享时间线追漂移时（最多 ±0.5%）会慢慢偏离样本计数，
     * 节拍器跟着它走，和录音台音轨（每块都按它定位）始终差不到 2 个样本。
     */
    static final long FOLLOW_SAMPLES = 2;

    private final LongSupplier serverNowNanos, blockLeadMicros;
    private final long resyncSamples;
    /** 跟随总线时：每块都把"咔嗒到耳朵"刷新成这一块的值（见 {@link #onBus}）。 */
    private final boolean refreshLead;
    private volatile Schedule schedule;
    /** 对齐那一块的真实提前量（微秒），−1 = 还没对齐 / 未知。音频线程写，主线程读。 */
    private volatile long anchoredLeadMicros = -1;
    // ---- 只在音频线程里用
    private Schedule anchored;
    private long pos;

    /** serverNowNanos：此刻的服务器纳秒（音频线程调用，必须零分配、无锁，如 ClockSync.serverNowNanos(System.nanoTime())）。 */
    public Metronome(LongSupplier serverNowNanos) { this(serverNowNanos, () -> -1L); }

    /** blockLeadMicros：当前混音块的提前量（输出线程调，如 RemoteMix.Bus::blockLeadMicros），零分配。 */
    public Metronome(LongSupplier serverNowNanos, LongSupplier blockLeadMicros) {
        this(serverNowNanos, blockLeadMicros, RESYNC_SAMPLES, false);
    }

    /** resyncSamples：位置和时钟差超过这么多样本就重新对齐（并重新记下提前量）。 */
    Metronome(LongSupplier serverNowNanos, LongSupplier blockLeadMicros, long resyncSamples, boolean refreshLead) {
        this.serverNowNanos = serverNowNanos;
        this.blockLeadMicros = blockLeadMicros;
        this.resyncSamples = resyncSamples;
        this.refreshLead = refreshLead;
    }

    /**
     * 混音总线上的节拍器（客户端用这个）：按总线的共享时钟（块时刻）定位，对齐时记下的是这一块的
     * "块时刻 → 出声"（{@link RemoteMix.Bus#chunkEarLeadMicros}），正好是录音补偿要的咔嗒到耳朵的延迟。
     * 共享时间线在追漂移（调速）时会慢慢偏离样本计数：偏出 2 个样本就重新对齐（跳 2～3 个样本，听不出来）、
     * 重新记下延迟。另外每块都把延迟刷新成这一块的值：ClockSync 的估计跳一下时，读数立刻变了而共享时间线要几秒才追上，
     * 这段时间里"块时刻 → 出声"跟着变，录音冻结时必须读到当下的值。
     */
    public static Metronome onBus(RemoteMix.Bus bus) {
        return new Metronome(bus::chunkServerNanos, bus::chunkEarLeadMicros, FOLLOW_SAMPLES, true);
    }

    /** 主线程：开始按 s 打拍。 */
    public void start(Schedule s) {
        anchoredLeadMicros = -1;
        schedule = s;
    }

    /** 咔嗒从渲染到被录音者听到的毫秒数（对齐那一块的真实提前量）；还没对齐或未知为 −1。 */
    public double clickToEarMs() {
        long us = anchoredLeadMicros;
        return us < 0 ? -1 : us / 1000.0;
    }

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
        if (s != anchored || Math.abs(clock - pos) > resyncSamples) {
            anchored = s;
            pos = clock;
            anchoredLeadMicros = blockLeadMicros.getAsLong();
        } else if (refreshLead) {
            long us = blockLeadMicros.getAsLong();
            if (us >= 0) anchoredLeadMicros = us;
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
