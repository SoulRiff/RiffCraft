package dev.riffcraft.jam.client;

import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.function.LongSupplier;

/**
 * 远程声源的混音总线（J1：附近玩家的实时音频；J2：循环投影复用同一接口）。
 * <p>输出线程（{@link RemoteMixOutput}）每块调用 {@link Bus#mix}：从每个 {@link MixSource} 取一块单声道样本，
 * 按距离衰减 × 听者增益、按听者朝向做等功率声像，叠加成交错立体声，最后夹到 [-1, 1]。
 * <p>线程约定：声源列表写时复制、整体替换（volatile 数组），音频线程只读快照，不加锁；
 * 听者状态是不可变的 {@link Listener}，主线程每 tick 换一个新的（双缓冲）。{@link Bus#mix} 零分配。
 * <p>位置用 {@link Vec3}：声源在主线程里换成新的不可变 Vec3 引用（volatile），音频线程只读引用、不分配，
 * 所以不需要额外的原始类型坐标。
 * <p><b>共享时钟</b>：装了服务器时钟（{@link Bus#setServerClock}）时，每次 {@link Bus#mix} 只读一次时钟，
 * 总线自己维护一条按样本数往前走的时间线，每块的服务器时刻 = 这次调用的基准 + 块偏移（{@link Bus#chunkServerNanos}）。
 * 节拍器和录音台音轨都按它定位、不各自读时钟，所以输出线程的调用抖动、一口气连混几块都不会让它们彼此错开。
 * 时间线跟踪的是"出声时刻"（读数 + 这一块的提前量），和这一块在一串里排第几、调用晚了多少都无关；
 * 每块"出声 − 块时刻"见 {@link Bus#chunkEarLeadMicros}（录音补偿用），平滑后的值见 {@link Bus#heardLeadNanos}（投影姿势用）。
 */
public final class RemoteMix {
    private RemoteMix() {}

    /** 一路声源。read 在音频线程调用：必须零分配、不加锁；返回 false = 这一块没声音（block 内容忽略）。 */
    public interface MixSource {
        boolean read(float[] block, int frames);

        /** 声源位置（世界坐标）；null = 位置未知，不混入（本机声源不看位置）。 */
        Vec3 position();

        /**
         * 本机声源（录音时的节拍器）：只有本机听得到，不按距离衰减、不做声像（居中），也不乘"其他玩家音量"
         * 和"听见其他玩家"开关，只乘 {@link Listener#localGain()}。
         */
        default boolean local() { return false; }

        /**
         * 投影声源（录音台音轨的回放）：和实时玩家一样按距离衰减、做声像，但乘 {@link Listener#projectionGain()}
         * （主音量 × 唱片机/音符盒），不乘"其他玩家音量"，也不受"听见其他玩家"开关影响。
         */
        default boolean projection() { return false; }

        /**
         * 音箱路由（录音台回放）：非 null 时这一路改从路由里的两只音箱各混一次，忽略 {@link #position()}；
         * null = 照常按位置混（投影）。主线程整体替换（volatile 引用），音频线程每块读一次；{@link #read} 仍每块只调一次。
         */
        default SpeakerRoute route() { return null; }

        /**
         * 路由切换的过渡状态（只有音频线程碰）。非 null 的声源，混音时把"左右声道总增益"在每块里线性过渡到新值：
         * null ↔ 音箱、音箱位置、增益（录音者走动、衰减开关）任何变化都是同一种平滑，不咔哒、不掉到静音。
         * null = 不参与过渡，完全按原来的路径混（唱机、实时玩家、节拍器）。
         */
        default RouteFade fade() { return null; }
    }

    /** 一路声源的路由过渡状态：上一块结束时左右声道的总增益。只在音频线程读写，不加锁。 */
    public static final class RouteFade {
        private float lastL, lastR;
        /** 上一块是否走了音箱路由（回到投影后还要再过渡一块）。 */
        private boolean engaged;
        /** 没有"上一块"可以接（刚开始 / 上一块没声音）：从目标直接起，不过渡。 */
        private boolean fresh = true;
    }

    /** 总线的采样率（输出设备都按 48 kHz 开）。 */
    public static final int SAMPLE_RATE = 48_000;

    /** 输出线程每次混的块大小：10 ms @ 48 kHz。 */
    public static final int BLOCK_FRAMES = 480;

    static final double NANOS_PER_FRAME = 1e9 / SAMPLE_RATE;
    /** 连续运行中，共享时间线和测得的出声时刻差超过 1 秒（换了服务器之类）才直接重新锚定；之内一律平滑追。 */
    static final long CLOCK_JUMP_NANOS = 1_000_000_000L;
    /** 两次 mix 之间的读数比混掉的帧数多出这么多（100 ms）：输出停过，直接重新锚定。 */
    static final long CLOCK_GAP_NANOS = 100_000_000L;
    /** 求最小误差的窗口：两段各 1 秒。 */
    static final long CLOCK_WINDOW_FRAMES = SAMPLE_RATE;
    /** 最小误差在 1 ms 内不调速（抖动的最小值落不到这么大）。 */
    static final long CLOCK_DEADBAND_NANOS = 1_000_000L;
    /** 误差到 10 ms 用满最大调速。 */
    static final long CLOCK_FULL_RATE_NANOS = 10_000_000L;
    static final double CLOCK_MAX_RATE = 0.005;

    /** 与服务器转发范围一致（ServerConfig liveAudio.range 默认 48）。 */
    public static final double RANGE = 48.0;

    /**
     * 距离衰减：a(d) = (1 − d/48)²，d ≤ 0 为 1，d ≥ 48 为 0。二次曲线：近处衰减慢、远处平滑收到 0，
     * 在 48 格处斜率也为 0（不会"啪"地一下消失），单调不增。
     */
    public static double attenuation(double dist) {
        if (!(dist > 0)) return 1.0;
        if (dist >= RANGE) return 0.0;
        double u = 1.0 - dist / RANGE;
        return u * u;
    }

    /** 听者总增益 = 主音量 × "唱片机/音符盒"类别音量 × 其他玩家音量；关闭"听见其他玩家"时为 0。 */
    public static float listenerGain(boolean hearOthers, double master, double records, double otherPlayers) {
        if (!hearOthers) return 0f;
        double g = master * records * otherPlayers;
        return g > 0 ? (float) g : 0f;
    }

    /** 投影声源的听者增益 = 主音量 × "唱片机/音符盒"类别音量（不乘"其他玩家音量"）。 */
    public static float projectionGain(double master, double records) {
        double g = master * records;
        return g > 0 ? (float) g : 0f;
    }

    /**
     * 声像 −1（全左）～ +1（全右）。MC 的 yaw：0 = 面朝 +Z，90 = 面朝 −X；右手方向 = (−cos yaw, 0, −sin yaw)。
     * (dx, dz) 是声源相对听者的水平偏移；重合时为 0。
     */
    public static double pan(double dx, double dz, float yawDeg) {
        double h = Math.sqrt(dx * dx + dz * dz);
        if (h < 1e-6) return 0.0;
        double yaw = Math.toRadians(yawDeg);
        double p = (dx * -Math.cos(yaw) + dz * -Math.sin(yaw)) / h;
        return Math.max(-1.0, Math.min(1.0, p));
    }

    /**
     * 每路声源的原始 PCM 监听（测试钩子用）：在距离衰减、听者增益（主音量等）之前调用，听者增益为 0 时也调用。
     * 输出线程里调：必须零分配、不加锁。has = false 时 block 内容无效（这一路这一块没声音）。
     */
    @FunctionalInterface
    public interface SourceTap {
        void onSource(MixSource source, float[] block, int frames, boolean has);
    }

    /**
     * 听者快照（主线程每 tick 新建一个，整体替换）。位置是眼睛位置。
     * gain 给远程声源（见 {@link #listenerGain}）；localGain 给本机声源（{@link MixSource#local()}，客户端用主音量）；
     * projectionGain 给投影声源（{@link MixSource#projection()}，见 {@link #projectionGain}）。
     */
    public record Listener(double x, double y, double z, float yawDeg, float gain, float localGain, float projectionGain) {
        public static final Listener SILENT = new Listener(0, 0, 0, 0f, 0f, 0f, 0f);

        /** 没有投影增益（projectionGain = 0）的写法。 */
        public Listener(double x, double y, double z, float yawDeg, float gain, float localGain) {
            this(x, y, z, yawDeg, gain, localGain, 0f);
        }

        /** 没有本机声源增益（localGain = 0）的写法。 */
        public Listener(double x, double y, double z, float yawDeg, float gain) {
            this(x, y, z, yawDeg, gain, 0f, 0f);
        }
    }

    /** 一条混音总线。 */
    public static final class Bus {
        private static final MixSource[] NONE = new MixSource[0];
        private volatile MixSource[] sources = NONE;
        private volatile Listener listener = Listener.SILENT;
        private volatile SourceTap tap;
        private final float[] scratch;
        /** 输出线程在每次 {@link #mix} 之前写：这一块从混音到出声的真实提前量（微秒），−1 = 未知。同一线程读写，不用 volatile。 */
        private long blockLeadMicros = -1;
        /** 服务器时钟（此刻的服务器纳秒）；null = 没装，块时刻未知。 */
        private volatile LongSupplier serverClock;
        // ---- 共享时间线：只在输出线程
        private boolean clockAnchored;
        private long heardTimeline;          // 下一次调用第 0 帧"应该"出声的服务器纳秒
        private double heardFrac;            // 小数部分
        private long earLeadNanos;           // 锚定时的出声提前量 K：块时刻 = 出声时刻 − K
        private double clockRate;            // 时间线相对样本数的速率偏差（追漂移用）
        private long winMin = Long.MAX_VALUE, prevWinMin = Long.MAX_VALUE;
        private long winFrames;
        private long callRawNanos = Long.MIN_VALUE;
        private long prevCallRaw;                // 上一次调用的读数
        private int prevCallFrames;              // 上一次调用混了多少帧
        private volatile boolean clockResetRequested;
        private long callBaseNanos = Long.MIN_VALUE;
        private double callRate;
        private long chunkServerNanos = Long.MIN_VALUE;
        private long chunkEarLeadMicros = -1;
        /** 平滑后的"出声 − 块时刻"（纳秒），每次调用最多更新一次；主线程读（投影姿势）。−1 = 未知。 */
        private volatile long heardLeadNanos = -1;
        private double heardLeadAvg;

        public Bus(int maxBlockFrames) { scratch = new float[Math.max(1, maxBlockFrames)]; }

        public synchronized void add(MixSource s) {
            MixSource[] cur = sources;
            for (MixSource c : cur) if (c == s) return;
            MixSource[] next = Arrays.copyOf(cur, cur.length + 1);
            next[cur.length] = s;
            sources = next;
        }

        public synchronized void remove(MixSource s) {
            MixSource[] cur = sources;
            int idx = -1;
            for (int i = 0; i < cur.length; i++) if (cur[i] == s) { idx = i; break; }
            if (idx < 0) return;
            MixSource[] next = new MixSource[cur.length - 1];
            System.arraycopy(cur, 0, next, 0, idx);
            System.arraycopy(cur, idx + 1, next, idx, cur.length - idx - 1);
            sources = next;
        }

        public synchronized void clear() { sources = NONE; }

        /** 当前声源快照（不要修改）。 */
        public MixSource[] sources() { return sources; }

        /** 总线上有没有本机声源（主线程用：有就要开输出设备，即使关了"听见其他玩家"）。 */
        public boolean hasLocalSource() {
            for (MixSource s : sources) if (s.local()) return true;
            return false;
        }

        /** 总线上有没有投影声源（主线程用：有就要开输出设备，即使关了"听见其他玩家"）。 */
        public boolean hasProjectionSource() {
            for (MixSource s : sources) if (s.projection()) return true;
            return false;
        }

        public void setListener(Listener l) { listener = l == null ? Listener.SILENT : l; }

        public Listener listener() { return listener; }

        /** 输出线程：下一次 {@link #mix} 的这一块要多久后出声（微秒；排在前面的块 + 设备延迟 − 当前块已播部分）。 */
        public void setBlockLeadMicros(long us) { blockLeadMicros = us; }

        /** 声源在 read 里读（输出线程）：当前这一块的提前量，见 {@link #setBlockLeadMicros}。 */
        public long blockLeadMicros() { return blockLeadMicros; }

        /** 装上服务器时钟（返回此刻的服务器纳秒；输出线程每次 mix 调一次，必须零分配、无锁）。null = 卸下。 */
        public void setServerClock(LongSupplier c) { serverClock = c; }

        /**
         * 输出线程（重新）打开设备时调：下一次 mix 直接重新锚定共享时间线。之前没有声音在放，没有连续性要保护；
         * 慢慢追（调速）只用于设备一直在跑时的漂移。
         */
        public void resetClock() { clockResetRequested = true; }

        /**
         * 声源在 read 里读（输出线程）：当前这一块第 0 帧对应的服务器纳秒（共享时间线上的值）；
         * 没装服务器时钟时为 {@link Long#MIN_VALUE}。
         */
        public long chunkServerNanos() { return chunkServerNanos; }

        /**
         * 声源在 read 里读（输出线程）：当前这一块从"块时刻"到真正出声的微秒数
         * = 这一块的提前量 + (这次调用读到的服务器时刻 − 块时刻)，正好是 出声时刻 − {@link #chunkServerNanos}。
         * 节拍器对齐时记下它当作"咔嗒到耳朵"的延迟。提前量未知或没装时钟时为 −1。
         */
        public long chunkEarLeadMicros() { return chunkEarLeadMicros; }

        /** 主线程读：平滑后的 出声时刻 − 块时刻（纳秒）；投影姿势按"此刻 − 它"取，和听到的声音对上。未知为 −1。 */
        public long heardLeadNanos() { return heardLeadNanos; }

        /**
         * 每次 mix 开头：读一次服务器时钟，测这次调用第 0 帧的出声时刻 H = 读数 + 提前量（提前量未知时用锚定时的 K），
         * 更新共享时间线，返回这次调用第 0 帧的块时刻（= 时间线上的出声时刻 − K）。
         * <ul>
         * <li>第一次、输出重新打开（{@link #resetClock}）、两次调用之间停过（读数多走了 {@link #CLOCK_GAP_NANOS} 以上）、
         *     或 H 和时间线差超过 {@link #CLOCK_JUMP_NANOS}：直接锚定（K = 这一块的提前量）；</li>
         * <li>之后时间线按混的样本数往前走。H 和"调用晚了多少""这一块排在一串里第几"都无关（晚了提前量就小，
         *     排在后面提前量就大），所以冷启动一口气排满、OpenAL 一串几块都不会把时间线往回拉，块时刻严格递增；</li>
         * <li>误差取一段窗口里的最小值（提前量未知时调用只会晚）；超过 {@link #CLOCK_DEADBAND_NANOS} 时按比例调速
         *     （最多 ±0.5%，10 ms 时用满）平滑追上，不跳。</li>
         * </ul>
         */
        private long advanceClock() {
            LongSupplier c = serverClock;
            if (c == null) { clockAnchored = false; callRawNanos = Long.MIN_VALUE; return Long.MIN_VALUE; }
            long raw = c.getAsLong();
            long leadUs = blockLeadMicros;
            long lead = leadUs >= 0 ? leadUs * 1000L : (clockAnchored ? earLeadNanos : 0L);
            long heard = raw + lead;
            long err = heard - heardTimeline;
            // 输出停过（调用之间隔得比混掉的帧数长 100 ms 以上）或刚重新打开：停的时候没声音，直接重新锚定
            boolean gap = clockAnchored && raw - prevCallRaw > (long) (prevCallFrames * NANOS_PER_FRAME) + CLOCK_GAP_NANOS;
            boolean reset = clockResetRequested;
            if (reset) clockResetRequested = false;
            callRawNanos = raw;
            prevCallRaw = raw;
            if (!clockAnchored || reset || gap || Math.abs(err) > CLOCK_JUMP_NANOS) {
                clockAnchored = true;
                heardTimeline = heard;
                heardFrac = 0;
                earLeadNanos = lead;
                clockRate = 0;
                winMin = prevWinMin = Long.MAX_VALUE;
                winFrames = 0;
                heardLeadAvg = lead;
                heardLeadNanos = lead;
                return heard - lead;
            }
            if (err < winMin) winMin = err;
            long m = Math.min(winMin, prevWinMin);
            if (Math.abs(m) > CLOCK_DEADBAND_NANOS) {
                double r = (double) m / CLOCK_FULL_RATE_NANOS * CLOCK_MAX_RATE;
                clockRate = Math.max(-CLOCK_MAX_RATE, Math.min(CLOCK_MAX_RATE, r));
            } else {
                clockRate = 0;
            }
            long base = heardTimeline - earLeadNanos;
            heardLeadAvg += (heard - base - heardLeadAvg) / 32.0;   // 平滑：抖动、一串里的位置都不影响投影
            heardLeadNanos = Math.round(heardLeadAvg);
            return base;
        }

        /** 每次 mix 结尾：时间线按混掉的帧数（× 调速）往前走。 */
        private void advanceTimeline(int frames) {
            prevCallFrames = frames;
            if (!clockAnchored) return;
            double adv = frames * NANOS_PER_FRAME * (1 + clockRate) + heardFrac;
            long whole = (long) Math.floor(adv);
            heardTimeline += whole;
            heardFrac = adv - whole;
            winFrames += frames;
            if (winFrames >= CLOCK_WINDOW_FRAMES) {
                prevWinMin = winMin;
                winMin = Long.MAX_VALUE;
                winFrames = 0;
            }
        }

        /** 装上/去掉原始 PCM 监听（null = 没有；默认没有）。 */
        public void setSourceTap(SourceTap t) { tap = t; }

        /**
         * 音频线程：把所有声源混成 frames 个交错立体声样本写进 out（覆盖，不累加）。零分配、无锁。
         * 每个声源每块都会被 read 一次（即使听不到），保证各自的缓冲按时间消耗。
         */
        public void mix(float[] out, int frames) {
            Arrays.fill(out, 0, 2 * frames, 0f);
            callBaseNanos = advanceClock();   // 没有声源也要走：时间线按真实输出的样本数前进
            callRate = clockRate;
            try {
                mixSources(out, frames);
            } finally {
                advanceTimeline(frames);
            }
        }

        private void mixSources(float[] out, int frames) {
            MixSource[] src = sources;
            if (src.length == 0) return;
            Listener l = listener;
            SourceTap tp = tap;
            long baseLead = blockLeadMicros;   // 本次调用第 0 帧的提前量；切块时每块往后加块偏移
            for (int off = 0; off < frames; off += scratch.length) {
                int n = Math.min(scratch.length, frames - off);
                blockLeadMicros = baseLead < 0 ? -1 : baseLead + (long) off * 1_000_000L / SAMPLE_RATE;
                chunkServerNanos = callBaseNanos == Long.MIN_VALUE ? Long.MIN_VALUE
                        : callBaseNanos + (long) Math.floor(off * NANOS_PER_FRAME * (1 + callRate));
                chunkEarLeadMicros = blockLeadMicros < 0 || callBaseNanos == Long.MIN_VALUE ? -1
                        : blockLeadMicros + Math.floorDiv(callRawNanos - chunkServerNanos, 1000L);
                for (MixSource s : src) {
                    boolean has;
                    try {
                        has = s.read(scratch, n);
                    } catch (Throwable t) {
                        continue;   // 一路声源出错不能让输出线程停下
                    }
                    if (tp != null) {
                        try { tp.onSource(s, scratch, n, has); } catch (Throwable ignored) { /* 监听出错不影响混音 */ }
                    }
                    if (!has) {
                        RouteFade rf = s.fade();
                        if (rf != null) rf.fresh = true;   // 这一块没声音：下次出声不接上一块的增益
                        continue;
                    }
                    if (s.local()) {   // 本机声源：居中、不衰减，左右各 × localGain
                        float g = l.localGain();
                        if (g <= 0f) continue;
                        int o = 2 * off;
                        for (int i = 0; i < n; i++) {
                            float v = scratch[i] * g;
                            out[o++] += v;
                            out[o++] += v;
                        }
                        continue;
                    }
                    float lg = s.projection() ? l.projectionGain() : l.gain();
                    RouteFade fade = s.fade();
                    SpeakerRoute route = s.route();
                    if (fade != null || route != null) {
                        mixRouted(out, 2 * off, n, s, route, fade, l, lg);
                        continue;
                    }
                    Vec3 p = s.position();
                    if (p == null || lg <= 0f) continue;
                    double dx = p.x - l.x(), dy = p.y - l.y(), dz = p.z - l.z();
                    double att = attenuation(Math.sqrt(dx * dx + dy * dy + dz * dz));
                    if (att <= 0) continue;
                    double pan = pan(dx, dz, l.yawDeg());
                    float g = (float) (att * lg);
                    // 等功率声像，居中时左右各 ×1（与本地音箱的声像同一约定）
                    float gl = g * (float) Math.sqrt(1.0 - pan);
                    float gr = g * (float) Math.sqrt(1.0 + pan);
                    int o = 2 * off;
                    for (int i = 0; i < n; i++) {
                        float v = scratch[i];
                        out[o++] += v * gl;
                        out[o++] += v * gr;
                    }
                }
            }
            blockLeadMicros = baseLead;
            clip(out, frames);
        }

        // 当前这一路的目标总增益（mixRouted 里算，音频线程）
        private float tgtL, tgtR;

        /** 把一条声源的一个叶子（位置 q、增益 legGain）按听者方向声像、距离衰减加进 tgtL / tgtR。 */
        private void addLeg(Vec3 q, float legGain, boolean unattenuated, Listener l, float lg) {
            if (q == null || legGain <= 0f || lg <= 0f) return;
            double dx = q.x - l.x(), dy = q.y - l.y(), dz = q.z - l.z();
            double att = unattenuated ? 1.0 : attenuation(Math.sqrt(dx * dx + dy * dy + dz * dz));
            if (att <= 0) return;
            double pan = pan(dx, dz, l.yawDeg());
            float g = (float) (att * lg) * legGain;
            tgtL += g * (float) Math.sqrt(1.0 - pan);
            tgtR += g * (float) Math.sqrt(1.0 + pan);
        }

        /**
         * 走音箱路由 / 带过渡状态的声源：目标左右总增益 = 各叶子（路由的两只音箱，或投影位置）的和；
         * 和上一块的总增益之间在这一块里线性过渡（只在路由参与的块里：上一块或这一块走了路由）。
         * 混音是线性的，总增益线性过渡就等于对每个叶子做交叉淡化。零分配。
         */
        private void mixRouted(float[] out, int o0, int n, MixSource s, SpeakerRoute route, RouteFade f, Listener l, float lg) {
            tgtL = 0f;
            tgtR = 0f;
            if (route != null) {
                addLeg(route.left(), route.gainL(), route.unattenuated(), l, lg);
                addLeg(route.right(), route.gainR(), route.unattenuated(), l, lg);
            } else {
                addLeg(s.position(), 1f, false, l, lg);
            }
            float fromL = tgtL, fromR = tgtR;
            if (f != null) {
                if (!f.fresh && (f.engaged || route != null)) { fromL = f.lastL; fromR = f.lastR; }
                f.lastL = tgtL;
                f.lastR = tgtR;
                f.engaged = route != null;
                f.fresh = false;
            }
            if (fromL == 0f && fromR == 0f && tgtL == 0f && tgtR == 0f) return;
            int o = o0;
            if (fromL == tgtL && fromR == tgtR) {
                for (int i = 0; i < n; i++) {
                    float v = scratch[i];
                    out[o++] += v * tgtL;
                    out[o++] += v * tgtR;
                }
                return;
            }
            float stepL = (tgtL - fromL) / n, stepR = (tgtR - fromR) / n;
            float gl = fromL, gr = fromR;
            for (int i = 0; i < n; i++) {
                gl += stepL;
                gr += stepR;
                float v = scratch[i];
                out[o++] += v * gl;
                out[o++] += v * gr;
            }
        }

        private static void clip(float[] out, int frames) {
            for (int i = 0, m = 2 * frames; i < m; i++) {
                float v = out[i];
                if (v > 1f) out[i] = 1f;
                else if (v < -1f) out[i] = -1f;
                else if (v != v) out[i] = 0f;   // NaN
            }
        }
    }

    // ---------------- 全局总线（客户端唯一一条；J2 投影也加到这里）

    private static final Bus GLOBAL = new Bus(BLOCK_FRAMES);

    public static Bus global() { return GLOBAL; }

    public static void addSource(MixSource s) { GLOBAL.add(s); }

    public static void removeSource(MixSource s) { GLOBAL.remove(s); }
}
