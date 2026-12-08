package dev.riffcraft.audio.io.wasapi;

/**
 * 独占模式爆音看门狗（纯逻辑，可在 Mac 上测）。有的驱动独占能打开却跑不稳：实测虚拟采集设备 iVCam 独占 3 ms 周期时
 * 驱动把事件合并（唤醒平均 7.75 ms、最长 16.6 ms），每个包都带 DATA_DISCONTINUITY，15 秒里 glitches(real)=2095、
 * underruns=3071——一直噼啪响；同一设备共享低延迟 0 glitch。真硬件（JAM BUDDY）独占 0 glitch，所以独占仍是默认，
 * 只有跑起来确实不稳才退。
 *
 * <p>监视线程（引擎的 100 ms 循环 / 探针的循环）每次喂一组<b>累计</b>值：时刻、真 glitch 数、欠载数、渲染周期数。
 * 音频线程上没有任何新工作：计数器是 {@link WasapiDuplex} 早就有的 volatile int。
 *
 * <h2>阈值（理由见 watchdog-report；终审 I1 / I2 修订）</h2>
 * <ul>
 *   <li><b>宽限期 {@value #GRACE_NS} ns（1 s）</b>：独占采集开头 0.8 s 静音保持、预填、取数闸门第一次攒余量都会有几次无害的欠载
 *       （JAM BUDDY 实测启动约 7 个）；宽限期结束时的第一个样本当基线，之前的计数全不算。</li>
 *   <li><b>只用完整窗口</b>：每 {@value #EVAL_NS} ns（1 s）评估一次，窗口 = 本次评估与至少 {@value #WINDOW_NS} ns（3 s）之前、
 *       最多再早一个评估间隔的那个样本之间的增量。没有完整 3 秒窗口时不评估——以前刚过宽限期就用 1 秒窗口，比例规则只要 8 个事件，
 *       启动欠载落在基线之后再加一次 GC 小卡顿就误锁（22 → 55 ms）。第一次评估在约 4 s。</li>
 *   <li><b>只看流开始后的 {@value #ACTIVE_NS} ns（15 s）</b>（裁定 I2）：坏驱动从一开始就不稳，几秒内就会触发；
 *       之后不再评估，长时间演奏中偶发的一阵爆音（系统负载、别的程序）不会永久锁定设备。</li>
 *   <li><b>触发</b>：窗口内 事件（glitch + 欠载）≥ {@value #MAX_EVENTS}；或 事件 ≥ {@value #MIN_EVENTS_FOR_RATE} 且
 *       事件 &gt; {@value #MAX_EVENT_RATE} × 窗口内的渲染周期数（2%）。3 ms 周期时两条都是"3 秒 20 个"；周期越长比例那条越先到，
 *       但至少 8 个事件——一次 GC 停顿（1 个 glitch + 几个闸门重新攒余量的欠载）到不了。</li>
 *   <li>只报一次：触发后 {@link #sample} 一直返回 false，{@link #tripped()} 为 true。</li>
 * </ul>
 * iVCam 的实测速率（每秒约 345 个事件对 333 个周期）在第一个完整窗口（约 4 s，&lt; 4.5 s）触发。
 * 只在一个线程上用（不加锁）。
 */
public final class ExclusiveWatchdog {
    public static final long GRACE_NS = 1_000_000_000L, EVAL_NS = 1_000_000_000L, WINDOW_NS = 3_000_000_000L;
    /** 只在流开始后这么久内评估（裁定 I2）。 */
    public static final long ACTIVE_NS = 15_000_000_000L;
    public static final double MAX_EVENT_RATE = 0.02;
    public static final int MAX_EVENTS = 20, MIN_EVENTS_FOR_RATE = 8;
    /** 评估样本环：窗口 / 间隔 + 基线 + 余量。 */
    private static final int SLOTS = 8;

    private final long startNs;
    private final long[] t = new long[SLOTS], g = new long[SLOTS], u = new long[SLOTS], p = new long[SLOTS];
    private int count, head;   // head = 下一个写入位置
    private boolean tripped;
    private long wG, wU, wP, wNs;

    public ExclusiveWatchdog(long startNs) { this.startNs = startNs; }

    /** 喂一组累计值；这次触发了返回 true（只一次）。 */
    public boolean sample(long nowNs, long glitches, long underruns, long renderPeriods) {
        if (tripped) return false;
        if (nowNs - startNs > ACTIVE_NS) return false;   // 只管流开始的头 15 秒
        if (count == 0) {
            if (nowNs - startNs < GRACE_NS) return false;
            push(nowNs, glitches, underruns, renderPeriods);   // 宽限期结束：基线
            return false;
        }
        if (nowNs - t[idx(count - 1)] < EVAL_NS) return false;
        push(nowNs, glitches, underruns, renderPeriods);
        // 窗口起点：最近的、离现在至少一个完整窗口的样本；太旧（监视线程停过）就不用
        int base = -1;
        for (int k = count - 2; k >= 0; k--) {
            int i = idx(k);
            if (nowNs - t[i] >= WINDOW_NS) { base = i; break; }
        }
        if (base < 0 || nowNs - t[base] > WINDOW_NS + EVAL_NS) return false;   // 还没有完整窗口 / 喂入断过
        int cur = idx(count - 1);
        wG = g[cur] - g[base];
        wU = u[cur] - u[base];
        wP = p[cur] - p[base];
        wNs = t[cur] - t[base];
        long events = wG + wU;
        if (events >= MAX_EVENTS || (events >= MIN_EVENTS_FOR_RATE && events > MAX_EVENT_RATE * wP)) {
            tripped = true;
            return true;
        }
        return false;
    }

    private int idx(int k) { return (head - count + k + SLOTS) % SLOTS; }

    private void push(long now, long gl, long ur, long per) {
        t[head] = now;
        g[head] = gl;
        u[head] = ur;
        p[head] = per;
        head = (head + 1) % SLOTS;
        if (count < SLOTS) count++;
    }

    public boolean tripped() { return tripped; }

    /** 最近一次评估（触发时就是触发的那次）窗口里的真 glitch 数。 */
    public long windowGlitches() { return wG; }

    public long windowUnderruns() { return wU; }

    public long windowPeriods() { return wP; }

    public double windowSeconds() { return wNs / 1e9; }
}
