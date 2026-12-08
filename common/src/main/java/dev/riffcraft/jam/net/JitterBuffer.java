package dev.riffcraft.jam.net;

/**
 * 抖动缓冲：按 20 ms 一帧存放 Opus 包（不透明 byte[]），不分配、不依赖加载器。
 * <p>单线程使用（由解码线程独占）。{@code seq} 按"帧"计数，16 位无符号、回绕；
 * 一个 2 帧的网络包就是两次 {@link #push}（seq、seq+1，同一个 arrivalNanos）。
 * <p><b>线程：</b>本类完全不线程安全，必须由解码线程独占。J1 Task 4 的集成必须在网络线程与
 * 解码线程之间放一个无锁 SPSC 交接（队列），由解码线程取出后再调用 push/pull。
 * <p><b>流停止判定：</b>欠载（缓冲空）期间最多容忍 1000 ms 无新包（当作网络抖动，输出 CONCEAL
 * 且不移动播放点，迟到帧仍可播）；超过 1000 ms 判定流已停止，输出 SILENCE 并重新缓冲/重新定基。
 * <p>自适应：用 RFC3550 风格的到达间隔偏差 EWMA（J）估计抖动，目标深度
 * = clamp(3*J, targetMs, 200ms)；深度持续高于 目标+1 帧 时每 2 次 pull 丢 1 帧追回目标。
 */
public final class JitterBuffer {
    public static final int FRAME_MS = 20;
    public static final int MAX_FRAME_BYTES = 400;
    public static final int MAX_TARGET_MS = 200;
    /** 环槽数，须是 2 的幂且整除 65536；64 槽 = 1.28 s，远大于 200ms 上限 + 突发余量。 */
    private static final int SLOTS = 64;
    private static final int MASK = SLOTS - 1;
    /** 欠载超过这么久没有新包，就认为流已停止 -> SILENCE 并重新缓冲。 */
    private static final long STOP_NANOS = 1_000_000_000L;
    private static final long FRAME_NANOS = FRAME_MS * 1_000_000L;
    /** 深度超出（目标+1帧）连续这么多次 pull（=100ms）才开始丢帧。 */
    private static final int OVER_PULLS_BEFORE_DROP = 5;

    public enum Kind { FRAME, CONCEAL, SILENCE }

    /**
     * pull 的结果视图，整个缓冲只有一个实例复用（每次 pull 都会改写它）。
     * <ul>
     * <li>{@code data()} 直接返回内部槽位数组，仅在<b>下一次 push 或 pull 之前</b>有效；
     *     调用方必须在此之前解码或自行拷贝，且只有前 {@code length()} 字节有效。</li>
     * <li>{@code data()} 在 CONCEAL 与 SILENCE 时为 null，{@code length()} 为 0。</li>
     * </ul>
     */
    public static final class Pull {
        private Kind kind = Kind.SILENCE;
        private byte[] data;
        private int length;
        public Kind kind() { return kind; }
        /** 仅 FRAME 非 null：内部槽位，下次 push/pull 前有效；数组容量 ≥ length。 */
        public byte[] data() { return data; }
        public int length() { return length; }
    }

    private final byte[][] bufs = new byte[SLOTS][MAX_FRAME_BYTES];
    private final int[] lens = new int[SLOTS];
    private final int[] seqs = new int[SLOTS];
    private final boolean[] present = new boolean[SLOTS];
    private final Pull result = new Pull();
    private final int targetMs;

    private boolean fresh = true;     // 下一次 push 重新定基
    private boolean started;
    private int nextSeq;              // 下一个要播的帧
    private int highest;              // 收到的最大 seq
    private long lastArrival;
    private long prevGroupArrival = Long.MIN_VALUE;
    private double jitterNanos;
    private boolean haveTransit;
    private long prevTransit;         // 上个包组的 (到达 - seq*20ms)
    private int overCount;
    public int droppedFrames, oversize, lateFrames;
    /** 同一帧（seq 相同、还在缓冲里）又到了一次：不再存、不会再播，只计数。已经播过的帧再到算 lateFrames。 */
    public int duplicateFrames;

    public JitterBuffer(int targetMs) {
        this.targetMs = Math.max(FRAME_MS, Math.min(MAX_TARGET_MS, targetMs));
    }

    private static int diff(int a, int b) { return (short) (a - b); }

    public void push(int seq, byte[] frame, long arrivalNanos) { push(seq, frame, frame.length, arrivalNanos); }

    public void push(int seq, byte[] frame, int length, long arrivalNanos) {
        seq &= 0xFFFF;
        if (length > MAX_FRAME_BYTES || length < 0) { oversize++; return; }
        if (fresh) {
            clearAll();
            nextSeq = highest = seq;
            fresh = false;
            haveTransit = false;
            overCount = 0;
        } else {
            int ahead = diff(seq, nextSeq);
            if (ahead < 0) {
                if (started || -ahead >= SLOTS) { lateFrames++; return; }
                // 尚未开播：允许乱序的更早帧把起点往前拉
                if (diff(highest, seq) >= SLOTS) { lateFrames++; return; }
                nextSeq = seq;
            } else if (ahead >= SLOTS) {
                // 序号跳得太远（对端重置/长时间断流）：重新同步
                clearAll();
                nextSeq = highest = seq;
                started = false;
                haveTransit = false;
                overCount = 0;
            }
        }
        int i = seq & MASK;
        if (present[i] && seqs[i] == seq) { duplicateFrames++; return; } // 重复
        System.arraycopy(frame, 0, bufs[i], 0, length);
        lens[i] = length;
        seqs[i] = seq;
        present[i] = true;
        if (diff(seq, highest) > 0) {
            highest = seq;
            updateJitter(seq, arrivalNanos);
        }
        lastArrival = arrivalNanos;
    }

    /** 每个"包组"（同一 arrivalNanos 的多帧）只更新一次抖动，避免 2 帧包把 J 顶高。 */
    private void updateJitter(int seq, long arrival) {
        if (arrival == prevGroupArrival) return;
        prevGroupArrival = arrival;
        long transit = arrival - (long) seqUnwrapped(seq) * FRAME_NANOS;
        if (haveTransit) {
            double d = Math.abs((double) (transit - prevTransit));
            d = Math.min(d, 60e6); // 截断：单次突发不应把目标顶满
            jitterNanos += (d - jitterNanos) / 16.0;
        }
        prevTransit = transit;
        haveTransit = true;
    }

    private int unwrapBase;
    private int lastSeqForUnwrap = -1;
    /** 把回绕的 seq 展开成单调递增整数，供 transit 计算。 */
    private int seqUnwrapped(int seq) {
        if (lastSeqForUnwrap >= 0) unwrapBase += diff(seq, lastSeqForUnwrap);
        else unwrapBase = seq;
        lastSeqForUnwrap = seq;
        return unwrapBase;
    }

    private void clearAll() {
        java.util.Arrays.fill(present, false);
        lastSeqForUnwrap = -1;
    }

    private int effTargetMs() {
        int adaptive = (int) (3 * jitterNanos / 1e6);
        return Math.max(targetMs, Math.min(MAX_TARGET_MS, adaptive));
    }

    /** 缓冲深度（毫秒）：从下一个要播的帧到最新到达的帧（含缺口）。 */
    public int depthMs() {
        if (fresh) return 0;
        int n = diff(highest, nextSeq) + 1;
        return n > 0 ? n * FRAME_MS : 0;
    }

    /** 丢掉缓冲里的一切：下一次 push 重新定基、重新攒到目标深度再开播（抖动估计保留）。 */
    public void reset() {
        fresh = true;
        started = false;
        overCount = 0;
    }

    public Pull pull(long nowNanos) {
        Pull r = result;
        r.data = null;
        r.length = 0;
        if (fresh) { r.kind = Kind.SILENCE; return r; }
        if (!started) {
            if (depthMs() >= effTargetMs()) started = true;
            else {
                if (nowNanos - lastArrival > STOP_NANOS) fresh = true;
                r.kind = Kind.SILENCE;
                return r;
            }
        }
        int depth = depthMs();
        if (depth == 0) {
            // 欠载：保持 nextSeq 不动，迟到的帧仍可播；久无新包则判定流停止
            overCount = 0;
            if (nowNanos - lastArrival > STOP_NANOS) { started = false; fresh = true; r.kind = Kind.SILENCE; }
            else r.kind = Kind.CONCEAL;
            return r;
        }
        // 追赶：深度持续高于 目标+1 帧 时，每 2 次 pull 多丢 1 帧
        if (depth > effTargetMs() + FRAME_MS) {
            overCount++;
            if (overCount >= OVER_PULLS_BEFORE_DROP && (overCount & 1) == 1 && depth > FRAME_MS) {
                present[nextSeq & MASK] = false;
                nextSeq = (nextSeq + 1) & 0xFFFF;
                droppedFrames++;
            }
        } else overCount = 0;

        int i = nextSeq & MASK;
        if (present[i] && seqs[i] == nextSeq) {
            present[i] = false;
            r.kind = Kind.FRAME;
            r.data = bufs[i];
            r.length = lens[i];
        } else {
            r.kind = Kind.CONCEAL; // 缺帧但后面已有帧：丢失
        }
        nextSeq = (nextSeq + 1) & 0xFFFF;
        return r;
    }

    public Pull pull() { return pull(System.nanoTime()); }
}
