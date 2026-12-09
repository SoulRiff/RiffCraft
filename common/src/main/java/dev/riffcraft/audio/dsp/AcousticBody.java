package dev.riffcraft.audio.dsp;

/**
 * 参数化木吉他琴箱（纯 DSP，单声道就地处理）。放在拾音器换声之后、效果器之前，只对木吉他型号生效。
 *
 * <p>链路：高通（去掉箱体做不出来的超低频）→ 箱体空气共振峰（Helmholtz，≈ 90–105 Hz）
 * → 面板共振（≈ 200 Hz、≈ 400 Hz 两个温和峰）→ 去"电吉他鼻音"（≈ 800 Hz–1 kHz 轻挖）
 * → 高频光泽搁架（≈ 6–8 kHz）→ 轻压缩（快起音、2:1）→ 早期反射（3–4 个 2–9 ms 抽头，带通后湿 12–15%，
 * 干路不延迟）→ 输出补偿（RMS 中性）。
 *
 * <p>取向：效仿踏板式"电转木"模拟器的三件事——低中频箱体共鸣、挖掉 800 Hz–1 kHz 的电吉他鼻音、抬高顶端空气感；
 * 再加几毫秒的箱内反射密度给出"箱子"感。共振频率取自常见实测量级：D 型大箱空气共振约 95–100 Hz，
 * Jumbo 箱体更大、略低且更宽，GA 中箱更小、略高且更弱。
 *
 * <p>实时规则：process 不分配、不加锁；反射环形缓冲按 max(采样率, 96 kHz) 预分配。
 * 换型 / reset：先约 2.5 ms 淡出，再清状态、约 5 ms 淡入，不爆音。type 为 null 时逐位直通。
 *
 * <p>线程约定：{@link #process} 与 {@link #reset} 只在音频线程调用；{@link #setType} 由
 * {@code ChainRunner.process}（同样在音频线程）每块按 {@code ChainConfig.bodyType} 调用——
 * pending 仍是 volatile，别的线程调用也安全，但不是预期用法。采样率固定在构造时；引擎换采样率时
 * 会重建 ChainRunner，连带重建本对象。
 */
public final class AcousticBody {

    public enum Type {
        D_TYPE, JUMBO, GA_CUT;

        /** 目录里的箱型 id → 类型；其它（含 null）为 null，表示不处理。 */
        public static Type fromBody(String body) {
            if (body == null) return null;
            return switch (body) {
                case "d_type" -> D_TYPE;
                case "jumbo" -> JUMBO;
                case "ga_cut" -> GA_CUT;
                default -> null;
            };
        }

        /**
         * 手上那把琴 → 箱型。电吉他为 null（不处理）；木吉他按目录 body，
         * 旧版木吉他（无目录条目，body 为 null）或未知 body 一律按 D 型。
         */
        public static Type forGuitar(boolean acoustic, String body) {
            if (!acoustic) return null;
            Type t = fromBody(body);
            return t != null ? t : D_TYPE;
        }
    }

    /** 每型参数表（Hz / Q / dB；反射抽头 ms 与增益）。 */
    private static final class Voice {
        final double hpHz, airHz, airQ, airDb, p1Hz, p1Q, p1Db, p2Hz, p2Q, p2Db,
                honkHz, honkQ, honkDb, shelfHz, shelfDb, trimDb;
        final double[] tapMs, tapGain;

        Voice(double hpHz, double airHz, double airQ, double airDb,
              double p1Hz, double p1Q, double p1Db, double p2Hz, double p2Q, double p2Db,
              double honkHz, double honkQ, double honkDb, double shelfHz, double shelfDb,
              double[] tapMs, double[] tapGain, double trimDb) {
            this.hpHz = hpHz; this.airHz = airHz; this.airQ = airQ; this.airDb = airDb;
            this.p1Hz = p1Hz; this.p1Q = p1Q; this.p1Db = p1Db; this.p2Hz = p2Hz; this.p2Q = p2Q; this.p2Db = p2Db;
            this.honkHz = honkHz; this.honkQ = honkQ; this.honkDb = honkDb; this.shelfHz = shelfHz; this.shelfDb = shelfDb;
            this.tapMs = tapMs; this.tapGain = tapGain; this.trimDb = trimDb;
        }
    }

    private static final Voice[] VOICES = {
            // D 型：低频最厚、中频挖得最深（经典 dreadnought "scooped" 声）
            new Voice(65, 92, 2.0, 5.0,
                    210, 1.6, 2.0, 400, 1.6, 1.5,
                    900, 1.0, -4.0, 7000, 3.5,
                    new double[]{2.3, 3.9, 5.8, 8.2}, new double[]{0.05, -0.04, 0.03, -0.02}, 1.3),
            // Jumbo：最宽的空气峰、中频挖得浅、整体最响
            new Voice(55, 82, 1.1, 5.5,
                    200, 1.6, 2.0, 380, 1.4, 1.5,
                    850, 0.9, -2.5, 6500, 3.5,
                    new double[]{2.7, 4.5, 6.6, 8.8}, new double[]{0.055, -0.045, 0.03, -0.02}, 1.0),
            // GA 缺角：空气峰最弱、面板偏高、光泽最多
            new Voice(75, 100, 1.8, 3.5,
                    230, 1.6, 1.5, 420, 1.5, 2.0,
                    1000, 1.2, -3.0, 5500, 5.5,
                    new double[]{2.0, 3.3, 4.8, 6.9}, new double[]{0.045, -0.035, 0.025, -0.015}, 0.8),
    };

    /** HOT 各型输出补偿（dB），在粉噪上量到 RMS 中性。 */
    private static final double HOT_TRIM_D = 1.7, HOT_TRIM_J = 1.5, HOT_TRIM_G = 1.4;   // J 比粉噪中性多 +0.2 dB：保持"Jumbo 最响"的箱型特征

    /**
     * 试听用的"重口"调音（审阅建议：默认调音可能太含蓄）。空气峰 +7–8 dB、Q 3–5 会"嗡"；
     * 窄面板模态（Q 6–10，≈ 220 / 450 Hz）；鼻音挖 −5–6 dB、Q 0.8、700–900 Hz；搁架 +5–6 dB；
     * 输出重新补偿到 RMS 中性。用户 A/B 试听后选定为游戏默认（2026-12-08）；{@link #VOICES} 留作含蓄版（SUBTLE）对照。
     * 每型输出补偿见 {@link #HOT_TRIM_D} 等。
     */
    private static final Voice[] HOT_VOICES = {
            new Voice(65, 95, 4.0, 7.5,
                    220, 8.0, 5.0, 450, 8.0, 4.0,
                    800, 0.8, -5.5, 7000, 5.5,
                    new double[]{2.3, 3.9, 5.8, 8.2}, new double[]{0.05, -0.04, 0.03, -0.02}, HOT_TRIM_D),
            new Voice(55, 85, 3.0, 8.0,
                    210, 6.0, 5.0, 440, 6.0, 4.0,
                    750, 0.8, -5.0, 6500, 5.0,
                    new double[]{2.7, 4.5, 6.6, 8.8}, new double[]{0.055, -0.045, 0.03, -0.02}, HOT_TRIM_J),
            new Voice(75, 102, 5.0, 7.0,
                    230, 10.0, 4.5, 460, 10.0, 4.5,
                    900, 0.8, -5.0, 5500, 6.0,
                    new double[]{2.0, 3.3, 4.8, 6.9}, new double[]{0.045, -0.035, 0.025, -0.015}, HOT_TRIM_G),
    };

    /** 调音表：HOT = 游戏默认（用户 A/B 选定）；SUBTLE = 最初的含蓄版，留作试听对照。包内可见，不进公开 API。 */
    enum Voicing { SUBTLE, HOT }

    private static final int NONE = 0, OUT = 1, IN = 2;
    private static final double MAX_TAP_MS = 10.0;
    /** 压缩：阈值 -18 dBFS、比例 2:1（增益 = sqrt(阈值/包络)），起音 5 ms、释放 150 ms。 */
    private static final float COMP_THRESH = (float) Math.pow(10, -18 / 20.0);

    private final float sr;
    private final Biquad hp, air, p1, p2, honk, shelf, top, sendHp, sendLp;
    private final float[] ring;
    private final int mask;
    private final int[] tapD = new int[4];
    private final float[] tapG = new float[4];
    private final float atk, rel, outStep, inStep;

    private volatile Type pending;
    private Voicing voicing = Voicing.HOT;
    private Type cur;
    private int w, state;
    /** reset() 请求：下一次 process 先淡出、再清状态、再淡入。 */
    private boolean resetReq;
    private float env, fade = 1f, trim = 1f;

    public AcousticBody(float sampleRate) {
        this.sr = sampleRate;
        hp = new Biquad(sr); air = new Biquad(sr); p1 = new Biquad(sr); p2 = new Biquad(sr);
        honk = new Biquad(sr); shelf = new Biquad(sr);
        top = new Biquad(sr, Biquad.LP, 15000, 0.707, 0);
        sendHp = new Biquad(sr, Biquad.HP, 300, 0.707, 0);
        sendLp = new Biquad(sr, Biquad.LP, 5000, 0.707, 0);
        int need = (int) Math.ceil(Math.max(sr, 96000f) * MAX_TAP_MS / 1000.0) + 1, size = 1;
        while (size < need) size <<= 1;
        ring = new float[size];
        mask = size - 1;
        atk = (float) Math.exp(-1.0 / (sr * 0.005));
        rel = (float) Math.exp(-1.0 / (sr * 0.150));
        outStep = 1f / Math.max(1, Math.round(sr * 0.0025f));
        inStep = 1f / Math.max(1, Math.round(sr * 0.005f));
    }

    /** null = 旁路（逐位直通）。实际切换在下一次 process 里淡出→清状态→淡入。见类注释的线程约定。 */
    public void setType(Type t) { pending = t; }

    /**
     * 清状态。只在音频线程调用。处理中（有箱型或正在淡变）时不立刻清：先约 2.5 ms 淡出，
     * 再清状态、约 5 ms 淡入（与换型同一条路径，不爆音）；稳态旁路时直接清。
     */
    public void reset() {
        if (cur == null && state == NONE) clear();
        else resetReq = true;
    }

    public void process(float[] buf, int n) {
        Type want = pending;
        if ((want != cur || resetReq) && state != OUT) state = OUT;
        if (cur == null && state == NONE) return;              // 稳态旁路：逐位直通
        for (int i = 0; i < n; i++) {
            float x = buf[i];
            float y = cur == null ? x : voice(x);
            if (state == OUT) {
                fade -= outStep;
                if (fade <= 0f) {
                    fade = 0f;
                    cur = pending;
                    apply(cur);
                    clear();
                    resetReq = false;
                    state = IN;
                }
            } else if (state == IN) {
                fade += inStep;
                if (fade >= 1f) {
                    fade = 1f;
                    state = pending != cur || resetReq ? OUT : NONE;
                }
            }
            buf[i] = y * fade;
            if (cur == null && state == NONE) {                 // 淡回旁路后剩余样本原样
                return;
            }
        }
    }

    private float voice(float x) {
        float y = top.process(shelf.process(honk.process(p2.process(p1.process(air.process(hp.process(x)))))));
        // 轻压缩：峰值包络，超过阈值部分 2:1
        float a = Math.abs(y);
        env = a > env ? atk * env + (1 - atk) * a : rel * env + (1 - rel) * a;
        if (env < 1e-12f) env = 0f;                            // 静音时别停在非规格化数上
        if (env > COMP_THRESH) y *= (float) Math.sqrt(COMP_THRESH / env);
        // 早期反射：带通后的送出进环形缓冲，干路不延迟
        ring[w] = sendLp.process(sendHp.process(y));
        float wet = 0f;
        for (int k = 0; k < 4; k++) wet += tapG[k] * ring[(w - tapD[k]) & mask];
        w = (w + 1) & mask;
        return (y + wet) * trim;
    }

    /** 包内 / 测试用：换调音表。在下一次 process 里走与换型相同的淡出→清状态→淡入。只在音频线程调用。 */
    void setVoicing(Voicing v) {
        if (v == null || v == voicing) return;
        voicing = v;
        if (cur != null) resetReq = true;
    }

    /** 测试用：第 k 个早期反射抽头的延迟（样本）。 */
    int tapDelay(int k) { return tapD[k]; }

    /** 测试用：压缩包络当前值。 */
    float envelope() { return env; }

    private void apply(Type t) {
        if (t == null) return;
        Voice v = (voicing == Voicing.HOT ? HOT_VOICES : VOICES)[t.ordinal()];
        hp.set(Biquad.HP, v.hpHz, 0.6, 0);                     // Q 0.6：略过阻尼，低切不鼓包
        air.set(Biquad.PEAK, v.airHz, v.airQ, v.airDb);
        p1.set(Biquad.PEAK, v.p1Hz, v.p1Q, v.p1Db);
        p2.set(Biquad.PEAK, v.p2Hz, v.p2Q, v.p2Db);
        honk.set(Biquad.PEAK, v.honkHz, v.honkQ, v.honkDb);
        shelf.set(Biquad.HIGHSHELF, v.shelfHz, 0.707, v.shelfDb);  // Biquad 的搁架固定斜率 S=1，忽略这里的 Q
        for (int k = 0; k < 4; k++) {
            tapD[k] = Math.max(1, (int) Math.round(v.tapMs[k] * sr / 1000.0));
            tapG[k] = (float) v.tapGain[k];
        }
        trim = (float) Math.pow(10, v.trimDb / 20);
    }

    private void clear() {
        hp.reset(); air.reset(); p1.reset(); p2.reset(); honk.reset(); shelf.reset(); top.reset();
        sendHp.reset(); sendLp.reset();
        java.util.Arrays.fill(ring, 0f);
        env = 0f;
        w = 0;
    }
}
