package dev.riffcraft.jam.record;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.api.AudioTap;
import dev.riffcraft.audio.ChainTap;
import dev.riffcraft.jam.client.LiveCapture;
import dev.riffcraft.jam.client.PcmRing;
import dev.riffcraft.jam.codec.OpusCodec;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadBegin;
import dev.riffcraft.jam.song.OpusTrackFile;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TimelineFrame;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.LongSupplier;
import java.util.function.LongUnaryOperator;
import java.util.function.Supplier;

/**
 * 客户端录一条音轨：
 * <pre>
 * 音频线程 ──tap（信号链输出，不含节拍器 / 远程声音）──▶ 每块记锚点（流下标, 本机纳秒）+ 重采样写环（复用 J1 LiveCapture）
 *        ──▶ 编码线程 RiffCraft-RecordEncode：按锚点算出录音起点在流里的下标，跳过之前的，取 lengthSamples 个样本，
 *            每 960 个编一帧 Opus 96 kbps ──▶ OpusTrackFile
 * 主线程 ──每 tick──▶ 20 Hz 采样本机状态成时间线；编完后拼"opus ++ 时间线"、算 sha256、交给 {@link UploadQueue} 限速上传
 * </pre>
 * <b>对齐</b>：录音起点 = 本机时刻经 ClockSync 换算后等于服务器录音起点 ms 的那个样本，再往后挪 L 个样本，
 * 这样踩在第 1 拍上的声音落在 0。L 按 DAW 惯例 = 输入延迟 + 回放输出延迟：
 * 节拍器咔嗒从渲染到出声（远程混音输出的延迟，预备拍和录音中采样取中位数）+ 拨弦到进 tap（引擎的 inputMs + blockMs）。
 * 引擎自己的输出排队和设备延迟不算（咔嗒不走那条路）。L 在起点冻结的那一刻读（引擎可能预备拍中途才开），
 * 时间线也往前挪同一个 L（时间线帧先按原始位置存，上传时再挪）。锚点取全部块的中位数，抗音频线程的调度抖动。
 * <p><b>线程</b>：arm / cancel / tick / sampleTimeline 只在主线程调；tap 在音频线程（零分配、无锁，只读 volatile 的当前会话）；
 * 每次录音一个会话、自带一个环，取消后旧编码线程自己退出，不会和新会话抢同一个环。
 */
public final class TrackRecorder {
    public static final int BITRATE = 96_000;
    public static final int FRAME = OpusCodec.FRAME;
    public static final int RATE = Song.SAMPLE_RATE;
    static final double NANOS_PER_SAMPLE = 1e9 / RATE;
    /** 采集环：约 1.4 秒（编码线程 5 ms 取一次）。 */
    static final int RING = 1 << 16;
    /** 音频线程锚点日志的容量（2 的幂）。 */
    static final int ANCHOR_LOG = 1024;
    /** 编码线程最多保留这么多个锚点求中位数。 */
    static final int ANCHOR_KEEP = 4096;
    /** 一个客户端 tick 的样本数：比录音起点早不到一个 tick 的时间线帧钳到 0，保证 0 处有帧。 */
    static final long TICK_SAMPLES = RATE / 20;
    /** 时间线最多这么多帧（不超过 SongPayloads.MAX_TIMELINE_BYTES）。 */
    static final int MAX_TIMELINE_FRAMES = (SongPayloads.MAX_TIMELINE_BYTES - 5) / Timeline.FRAME_BYTES;
    /** L 的合理上限（1 秒）：时间线原始帧多留这么多，挪完 L 还能盖住整轮。 */
    static final long MAX_LATENCY_SAMPLES = RATE;
    /** 节拍器输出延迟最多保留这么多个样本求中位数（20 Hz，约 3 分钟）。 */
    static final int CLICK_KEEP = 4096;
    /** 录音结束（含延迟）后这么久采集还没满（演奏停了、音频线程不来块），就用静音补齐收尾。 */
    static final long FLUSH_GRACE_MS = 1000;
    /** 录音结束后这么久还没走完（服务器没回到空闲），就放弃。 */
    static final long GIVE_UP_MS = SongService.UPLOAD_TIMEOUT_MS + 5000;

    /** 吉他外观与皮肤（投影用；不随时间变）。strapColor = 染料序号，没背带为 −1。 */
    public record Look(String guitarId, int color, int strapColor, boolean strung, byte[] skinPng, String skinTextures,
                       boolean slimArms) {
        public static final Look NONE = new Look("", 0, -1, false, new byte[0], "", false);
    }

    /** 按 COUNT_IN 状态算出的录音起点（服务器 ms）与长度（样本）。 */
    public record Arming(long startServerMs, long lengthSamples) {}

    private final LongSupplier nanoClock;
    private final LongUnaryOperator serverNanosAt;
    private final DoubleSupplier pluckToTapMs, clickToEarMs;
    private final Supplier<LiveCapture.FrameEncoder> encoders;
    private final boolean background;
    private final UploadQueue queue;
    private final Tap tap = new Tap();
    private final DoubleSupplier progress = this::uploadProgress;
    private volatile Session session;

    /**
     * @param nanoClock     本机单调纳秒（System::nanoTime）
     * @param serverNanosAt 本机纳秒 → 服务器纳秒（ClockSync::serverNowNanos）
     * @param pluckToTapMs  拨弦到进 tap（引擎 inputMs + blockMs），起点冻结时在编码线程里读
     * @param clickToEarMs  节拍器渲染到出声（远程混音输出延迟，毫秒；负数 = 未知），主线程每 tick 采样
     * @param encoders      编码器工厂（在编码线程里调用）
     * @param sender        发包（主线程调用）
     * @param background    true = 开后台编码线程；false = 在 tick 里同步编码（测试用）
     */
    public TrackRecorder(LongSupplier nanoClock, LongUnaryOperator serverNanosAt, DoubleSupplier pluckToTapMs,
                         DoubleSupplier clickToEarMs, Supplier<LiveCapture.FrameEncoder> encoders,
                         Consumer<CustomPacketPayload> sender, boolean background) {
        this.nanoClock = nanoClock;
        this.serverNanosAt = serverNanosAt;
        this.pluckToTapMs = pluckToTapMs;
        this.clickToEarMs = clickToEarMs;
        this.encoders = encoders;
        this.background = background;
        this.queue = new UploadQueue(sender);
    }

    /** 默认的 Opus 96 kbps 编码器工厂。 */
    public static Supplier<LiveCapture.FrameEncoder> opusEncoders() {
        return () -> OpusCodec.encoder(BITRATE)::encode;
    }

    /** 要装到 RiffCraftApi.addOutputTap 上的监听（装一次即可，没在录时什么都不做）。 */
    public AudioTap tap() { return tap; }

    // ───────────── 纯函数 ─────────────

    /** 拨弦到进 tap（毫秒）= 引擎的输入缓冲 + 处理块；引擎自己的输出排队和设备延迟不算（咔嗒不走那条路）。 */
    public static double pluckToTapMs(dev.riffcraft.audio.io.LatencyEstimate e) {
        return e == null ? 0 : e.inputMs() + e.blockMs();
    }

    /** 按了录音以后这么久内还没收到预备拍状态，也算"待录"（不关预热的输出设备）。 */
    public static final long RECORD_REQUEST_HOLD_MS = 3000;

    /** 本机有没有待录的一条：在录 / 状态说我在预备拍 / 刚按了录音。 */
    public static boolean recordPending(boolean recorderActive, boolean countInForMe, long sinceRequestMs) {
        return recorderActive || countInForMe || (sinceRequestMs >= 0 && sinceRequestMs <= RECORD_REQUEST_HOLD_MS);
    }

    /** 补偿量（毫秒）= 拨弦到 tap + 咔嗒渲染到出声；未知（负数 / 非数）的一项按 0。 */
    public static double roundTripMs(double pluckToTapMs, double clickToEarMs) {
        return (pluckToTapMs > 0 && Double.isFinite(pluckToTapMs) ? pluckToTapMs : 0)
                + (clickToEarMs > 0 && Double.isFinite(clickToEarMs) ? clickToEarMs : 0);
    }

    /** 补偿量（毫秒）→ 样本数；未知或非法按 0。 */
    public static int latencySamples(double ms) {
        return ms > 0 && Double.isFinite(ms) ? (int) Math.round(ms * RATE / 1000.0) : 0;
    }

    /** 采集流第 0 个样本对应的服务器纳秒：各块锚点（流下标, 服务器纳秒）推出来的值取中位数。n 必须 ≥ 1。 */
    public static double streamOriginServerNanos(long[] idx, long[] serverNanos, int n) {
        double[] o = new double[n];
        for (int i = 0; i < n; i++) o[i] = serverNanos[i] - idx[i] * NANOS_PER_SAMPLE;
        Arrays.sort(o);
        return (n & 1) == 1 ? o[n / 2] : (o[n / 2 - 1] + o[n / 2]) / 2;
    }

    /** 录音起点在采集流里的下标：服务器录音起点那一刻的样本，再往后 L 个（L 样本后才进 tap 的吉他声落在 0）。 */
    public static long startIndex(double originServerNanos, long startServerMs, int latencySamples) {
        return Math.round((startServerMs * 1_000_000.0 - originServerNanos) / NANOS_PER_SAMPLE) + latencySamples;
    }

    /** 时间线：服务器时刻 → 本轨采样位置（和音频一样往前挪 L）。 */
    public static long timelinePos(long serverNowNanos, long startServerMs, int latencySamples) {
        return Math.round((serverNowNanos - startServerMs * 1_000_000.0) / NANOS_PER_SAMPLE) - latencySamples;
    }

    /** 录音台状态说"我在预备拍"时，录音起点 = 阶段开始 + 1 小节，长度 = 一轮；否则 null。 */
    public static Arming armingFor(SongState st, UUID me) {
        if (st == null || me == null || !me.equals(st.recorder()) || st.phase() != RecPhase.COUNT_IN
                || st.phaseStartedAtServerMs() < 0) return null;
        return new Arming(st.phaseStartedAtServerMs() + st.song().barMs(), st.song().loopSamples());
    }

    /** 录音台还要不要我这一条：还在、录音者是我、不在空闲。否则（拆了、别人在录、回到空闲）就收手。 */
    public static boolean deskWantsUs(SongState st, UUID me) {
        return st != null && me != null && me.equals(st.recorder()) && st.phase() != RecPhase.IDLE;
    }

    // ───────────── 主线程 ─────────────

    /** 开始一条录音（替换掉进行中的）。startServerMs = 服务器录音起点，lengthSamples = 一轮的样本数。 */
    public void arm(BlockPos desk, long startServerMs, long lengthSamples) {
        if (lengthSamples < 1 || lengthSamples > SongPayloads.MAX_SAMPLES) throw new IllegalArgumentException("length " + lengthSamples);
        cancel();
        Session s = new Session(desk.immutable(), startServerMs, lengthSamples);
        session = s;
        if (background) {
            Thread t = new Thread(() -> s.run(encoders), "RiffCraft-RecordEncode");
            t.setDaemon(true);
            t.start();
        }
    }

    /** 设置这一条的外观（arm 之后、上传之前）。 */
    public void setLook(Look look) {
        Session s = session;
        if (s != null) s.look = look == null ? Look.NONE : look;
    }

    /** 取消并丢掉一切（录音中、编码中、上传中都行）。 */
    public void cancel() {
        Session s = session;
        session = null;
        queue.drop();
        if (s != null) {
            s.capturing = false;
            s.cancelled = true;
            Thread t = s.thread;
            if (t != null) LockSupport.unpark(t);
        }
    }

    public boolean active() { return session != null; }

    /** 正在录 / 传的录音台；没有为 null。 */
    public BlockPos desk() {
        Session s = session;
        return s == null ? null : s.desk;
    }

    /** 这一条已经编码完（可以上传了 / 已在上传）。 */
    public boolean encoded() {
        Session s = session;
        return s != null && s.result != null;
    }

    /** 上传进度（已发包 / 总包数）；没在上传为 −1。 */
    public double uploadProgress() { return session == null ? -1 : queue.progress(); }

    /** 同上（给录音台面板读）。 */
    public DoubleSupplier progress() { return progress; }

    /** 时间线采样间隔（样本）：一般每 tick 一帧（2400）；一轮太长、帧数会超上限时隔几个 tick 采一帧。没在录为 −1。 */
    long timelineIntervalSamples() {
        Session s = session;
        return s == null ? -1 : s.interval;
    }

    /** 按一轮长度定采样间隔：原始帧要盖住 [−TICK − L上限, 一轮 + L上限)，总数不超过上限。 */
    static long intervalFor(long length) {
        long span = length + 2 * MAX_LATENCY_SAMPLES + 2 * TICK_SAMPLES;
        long ticks = (span + TICK_SAMPLES - 1) / TICK_SAMPLES;
        long stride = Math.max(1, (ticks + MAX_TIMELINE_FRAMES - 1) / MAX_TIMELINE_FRAMES);
        return stride * TICK_SAMPLES;
    }

    /**
     * 主线程每 tick（20 Hz）：采一帧本机状态。先按原始位置（t − 起点，还没挪 L）存，上传时用冻结的 L 再挪、钳、截。
     * 一轮很长时按 {@link #timelineIntervalSamples} 隔帧采样。
     */
    public void sampleTimeline(long serverNowNanos, boolean playing, byte level, float strumPhase,
                               float yaw, float pitch, float bodyYaw, Vec3 pos) {
        Session s = session;
        if (s == null || s.result != null) return;
        long raw = timelinePos(serverNowNanos, s.startServerMs, 0);
        if (raw < -TICK_SAMPLES - MAX_LATENCY_SAMPLES || raw >= s.length + MAX_LATENCY_SAMPLES) return;
        if (!s.raw.isEmpty() && raw < s.raw.get(s.raw.size() - 1).raw() + s.interval - TICK_SAMPLES / 2) return;
        s.raw.add(new RawFrame(raw, playing, level, strumPhase, yaw, pitch, bodyYaw, pos));
    }

    /** 一帧还没挪 L 的时间线。 */
    private record RawFrame(long raw, boolean playing, byte level, float strum, float yaw, float pitch, float bodyYaw, Vec3 pos) {}

    /** 挪好 L 的时间线，以及投影基准（第一帧）：音轨偏移 = 基准位置 − 录音台底面中心、朝向。 */
    private record Built(List<TimelineFrame> frames, Vec3 offset, float yaw) {}

    /** 用 L 把原始帧挪成音轨时间线：早于起点一个 tick 以内的钳到 0，更早的和一轮之后的丢掉；第一帧做基准。 */
    private static Built build(Session s, int latency) {
        List<TimelineFrame> out = new ArrayList<>();
        Vec3 base = null;
        Vec3 offset = Vec3.ZERO;
        float yaw = 0;
        long last = 0;
        for (RawFrame r : s.raw) {
            long p = r.raw() - latency;
            if (p < -TICK_SAMPLES || p >= s.length) continue;
            if (out.size() >= MAX_TIMELINE_FRAMES) break;
            p = Math.max(Math.max(0, p), last);
            last = p;
            if (base == null) {
                base = r.pos();
                offset = base.subtract(Vec3.atBottomCenterOf(s.desk));
                yaw = r.yaw();
            }
            out.add(new TimelineFrame((int) p, r.playing(), r.level(), r.strum(), r.yaw(), r.pitch(), r.bodyYaw(), r.pos().subtract(base)));
        }
        return new Built(out, offset, yaw);
    }

    /** 测试用：冻结的 L（样本）；还没冻结为 −1。 */
    int lastLatencySamples() {
        Session s = session;
        return s == null ? -1 : s.latency;
    }

    /** 测试用：按冻结的 L 挪好的时间线。 */
    List<TimelineFrame> lastTimeline() {
        Session s = session;
        return s == null ? List.of() : build(s, Math.max(0, s.latency)).frames();
    }

    /** 测试用：按给定 L 挪好的时间线。 */
    List<TimelineFrame> timelineForTest(int latency) {
        Session s = session;
        return s == null ? List.of() : build(s, latency).frames();
    }

    /** 主线程每 tick：同步模式下推进编码；到时间收尾采集；编完就开始上传；推进上传。 */
    public void tick(long nowMs, long serverNowNanos) {
        Session s = session;
        if (s == null) return;
        long serverMs = Math.floorDiv(serverNowNanos, 1_000_000L);
        if (s.cancelled) {   // 编码器建不起来等：会话自己死了
            cancel();
            return;
        }
        long endMs = s.startServerMs + Math.round(s.length * 1000.0 / RATE);
        if (s.latency < 0) s.sampleClick(clickToEarMs.getAsDouble());   // 起点冻结前（预备拍、录音开头）采节拍器输出延迟
        if (serverMs > endMs + MAX_LATENCY_SAMPLES * 1000L / RATE + FLUSH_GRACE_MS) s.flush = true;
        if (serverMs > endMs + GIVE_UP_MS) {
            RiffCraft.LOG.warn("Recording at {} never finished; dropped", s.desk);
            cancel();
            return;
        }
        if (!background) s.pump(encoders);
        if (s.cancelled) {
            cancel();
            return;
        }
        if (s.result != null && !queue.active() && serverMs >= endMs - SongService.EARLY_UPLOAD_MS) startUpload(s);
        queue.tick(nowMs);
    }

    private void startUpload(Session s) {
        try {
            byte[] opus = s.result;
            Built b = build(s, Math.max(0, s.latency));
            byte[] tl = Timeline.encode(b.frames());
            byte[] all = Arrays.copyOf(opus, opus.length + tl.length);
            System.arraycopy(tl, 0, all, opus.length, tl.length);
            List<byte[]> chunks = SongPayloads.split(all, SongPayloads.CHUNK_BYTES);
            Look l = s.look;
            TrackUploadBegin begin = new TrackUploadBegin(s.desk, s.uploadId, all.length, chunks.size(),
                    ChunkAssembler.sha256Hex(all), (int) s.length, tl.length, b.offset(), b.yaw(), l.guitarId(), l.color(),
                    l.strapColor(), l.strung(), l.skinPng(), l.skinTextures(), l.slimArms());
            queue.start(begin, chunks);
        } catch (RuntimeException e) {
            RiffCraft.LOG.warn("Cannot upload recorded track: {}", e.toString());
            cancel();
        }
    }

    // ───────────── 音频线程 ─────────────

    /** 录音的 tap：只在会话采集期间工作。零分配、无锁。 */
    private final class Tap implements AudioTap, ChainTap {
        @Override
        public void onChainBlock(float[] mono, int frames, float chainGainLeft, float chainGainRight, float sampleRate) {
            onBlock(mono, frames, chainGainLeft, chainGainRight, sampleRate);
        }

        @Override
        public void onBlock(float[] mono, int frames, float gainLeft, float gainRight, float sampleRate) {
            Session s = session;
            if (s == null || !s.capturing || frames <= 0) return;
            s.anchor(s.ring.written(), nanoClock.getAsLong());
            s.capture.onChainBlock(mono, frames, gainLeft, gainRight, sampleRate);
        }
    }

    // ───────────── 会话 ─────────────

    private final class Session {
        final BlockPos desk;
        final long startServerMs, length;
        /** 时间线采样间隔（样本）。 */
        final long interval;
        /** 冻结的 L（样本），编码线程在起点冻结时写；之前为 −1。 */
        volatile int latency = -1;
        /** 节拍器输出延迟样本的中位数（毫秒），主线程发布给编码线程；还没有样本为 −1。 */
        volatile double clickMedianMs = -1;
        final UUID uploadId = UUID.randomUUID();
        final PcmRing ring = new PcmRing(RING);
        final LiveCapture capture = new LiveCapture(ring);   // 只用它的"重采样 + 写环"（不开它的编码线程）
        // 锚点日志：音频线程写，编码线程读
        final long[] logIdx = new long[ANCHOR_LOG], logNanos = new long[ANCHOR_LOG];
        volatile long logCount;
        volatile boolean capturing = true, cancelled, flush;
        volatile byte[] result;
        volatile Thread thread;
        // 主线程
        volatile Look look = Look.NONE;
        final List<RawFrame> raw = new ArrayList<>();
        final double[] clicks = new double[CLICK_KEEP];
        int clickCount;
        // 编码线程
        LiveCapture.FrameEncoder encoder;
        final long[] keptIdx = new long[ANCHOR_KEEP], keptServer = new long[ANCHOR_KEEP];
        int kept, keptNext;
        long logRead;
        long readIdx, captured;
        boolean frozen;
        final float[] frame = new float[FRAME];
        int fill;
        final List<byte[]> opusFrames = new ArrayList<>();
        final byte[] out = new byte[OpusCodec.MAX_PACKET];

        Session(BlockPos desk, long startServerMs, long length) {
            this.desk = desk;
            this.startServerMs = startServerMs;
            this.length = length;
            this.interval = intervalFor(length);
            capture.setArmed(true);
        }

        /** 主线程：记一个节拍器输出延迟样本（未知的不记），重新发布中位数。 */
        void sampleClick(double ms) {
            if (!(ms >= 0) || !Double.isFinite(ms) || clickCount >= CLICK_KEEP) return;
            clicks[clickCount++] = ms;
            double[] c = Arrays.copyOf(clicks, clickCount);
            Arrays.sort(c);
            int n = c.length;
            clickMedianMs = (n & 1) == 1 ? c[n / 2] : (c[n / 2 - 1] + c[n / 2]) / 2;
        }

        /** 编码线程：此刻的 L（样本）= 拨弦到 tap（现读）+ 节拍器输出延迟（中位数；没样本就现读）。 */
        int currentLatency() {
            double click = clickMedianMs;
            if (click < 0) click = clickToEarMs.getAsDouble();
            return latencySamples(roundTripMs(pluckToTapMs.getAsDouble(), click));
        }

        /** 音频线程：记一个锚点。 */
        void anchor(long idx, long nanos) {
            long c = logCount;
            int i = (int) (c & (ANCHOR_LOG - 1));
            logIdx[i] = idx;
            logNanos[i] = nanos;
            logCount = c + 1;
        }

        /** 后台编码线程主循环。 */
        void run(Supplier<LiveCapture.FrameEncoder> factory) {
            thread = Thread.currentThread();
            while (!cancelled && result == null) {
                pump(factory);
                if (result == null) LockSupport.parkNanos(5_000_000L);
            }
        }

        /** 编码线程（或同步模式下的主线程）：把环里能处理的都处理掉。 */
        void pump(Supplier<LiveCapture.FrameEncoder> factory) {
            if (cancelled || result != null) return;
            if (encoder == null) {
                try {
                    encoder = factory.get();
                } catch (Throwable t) {
                    RiffCraft.LOG.error("Recording encoder unavailable", t);
                    cancelled = true;
                    capturing = false;
                    return;
                }
            }
            drainAnchors();
            if (!frozen) {
                if (kept == 0) {
                    if (!flush) return;
                    freeze(currentLatency());   // 一块都没来过：整条按静音收尾
                } else {
                    int lat = currentLatency();   // 冻结前每次都现读：引擎可能预备拍中途才开
                    long start = startIndex(streamOriginServerNanos(keptIdx, keptServer, kept), startServerMs, lat);
                    if (readIdx >= start) {
                        freeze(lat);
                        zeros(readIdx - start);   // 开始采集时起点已经过了：前面补静音
                    } else {
                        int skip = (int) Math.min(ring.available(), start - readIdx);
                        ring.skip(skip);
                        readIdx += skip;
                        if (readIdx == start) freeze(lat);
                    }
                }
            }
            if (frozen) {
                while (captured < length && ring.available() > 0) {
                    int n = (int) Math.min(Math.min(FRAME - fill, ring.available()), length - captured);
                    ring.read(frame, fill, n);
                    fill += n;
                    readIdx += n;
                    captured += n;
                    if (fill == FRAME) emit();
                }
                if (flush) zeros(length - captured);
            }
            if (captured >= length) finish();
        }

        /** 起点定下：之后的 L（音频与时间线共用）就是这一个。 */
        private void freeze(int lat) {
            frozen = true;
            latency = lat;
        }

        private void drainAnchors() {
            long c = logCount;
            if (c - logRead > ANCHOR_LOG) logRead = c - ANCHOR_LOG / 2;   // 落后太多（不会发生）：丢掉可能被覆盖的旧条目
            for (; logRead < c; logRead++) {
                int i = (int) (logRead & (ANCHOR_LOG - 1));
                keptIdx[keptNext] = logIdx[i];
                keptServer[keptNext] = serverNanosAt.applyAsLong(logNanos[i]);
                keptNext = (keptNext + 1) % ANCHOR_KEEP;
                if (kept < ANCHOR_KEEP) kept++;
            }
        }

        /** 补 n 个静音样本（不超过剩余长度）。 */
        private void zeros(long n) {
            n = Math.min(n, length - captured);
            while (n > 0) {
                int k = (int) Math.min(FRAME - fill, n);
                Arrays.fill(frame, fill, fill + k, 0f);
                fill += k;
                captured += k;
                n -= k;
                if (fill == FRAME) emit();
            }
        }

        private void emit() {
            byte[] f;
            try {
                int n = encoder.encode(frame, out);
                f = Arrays.copyOf(out, Math.max(0, n));
            } catch (RuntimeException e) {
                f = new byte[0];   // 坏帧：回放端按丢包补偿
            }
            opusFrames.add(f);
            fill = 0;
        }

        private void finish() {
            capturing = false;
            if (fill > 0) {
                Arrays.fill(frame, fill, FRAME, 0f);
                emit();
            }
            result = new OpusTrackFile(0, List.copyOf(opusFrames)).encode();
        }
    }
}
