package dev.riffcraft.jam.client;

import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

/**
 * 远程声源的混音总线（J1：附近玩家的实时音频；J2：循环投影复用同一接口）。
 * <p>输出线程（{@link RemoteMixOutput}）每块调用 {@link Bus#mix}：从每个 {@link MixSource} 取一块单声道样本，
 * 按距离衰减 × 听者增益、按听者朝向做等功率声像，叠加成交错立体声，最后夹到 [-1, 1]。
 * <p>线程约定：声源列表写时复制、整体替换（volatile 数组），音频线程只读快照，不加锁；
 * 听者状态是不可变的 {@link Listener}，主线程每 tick 换一个新的（双缓冲）。{@link Bus#mix} 零分配。
 * <p>位置用 {@link Vec3}：声源在主线程里换成新的不可变 Vec3 引用（volatile），音频线程只读引用、不分配，
 * 所以不需要额外的原始类型坐标。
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
    }

    /** 总线的采样率（输出设备都按 48 kHz 开）。 */
    public static final int SAMPLE_RATE = 48_000;

    /** 输出线程每次混的块大小：10 ms @ 48 kHz。 */
    public static final int BLOCK_FRAMES = 480;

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

        /** 装上/去掉原始 PCM 监听（null = 没有；默认没有）。 */
        public void setSourceTap(SourceTap t) { tap = t; }

        /**
         * 音频线程：把所有声源混成 frames 个交错立体声样本写进 out（覆盖，不累加）。零分配、无锁。
         * 每个声源每块都会被 read 一次（即使听不到），保证各自的缓冲按时间消耗。
         */
        public void mix(float[] out, int frames) {
            Arrays.fill(out, 0, 2 * frames, 0f);
            MixSource[] src = sources;
            if (src.length == 0) return;
            Listener l = listener;
            SourceTap tp = tap;
            long baseLead = blockLeadMicros;   // 本次调用第 0 帧的提前量；切块时每块往后加块偏移
            for (int off = 0; off < frames; off += scratch.length) {
                int n = Math.min(scratch.length, frames - off);
                blockLeadMicros = baseLead < 0 ? -1 : baseLead + (long) off * 1_000_000L / SAMPLE_RATE;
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
                    if (!has) continue;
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
                    Vec3 p = s.position();
                    float lg = s.projection() ? l.projectionGain() : l.gain();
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
