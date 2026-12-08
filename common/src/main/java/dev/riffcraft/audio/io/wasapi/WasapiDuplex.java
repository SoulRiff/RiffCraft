package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.FloatRing;
import dev.riffcraft.audio.io.PcmCodec;
import dev.riffcraft.audio.io.RealtimeProcessor;
import dev.riffcraft.audio.io.RingRender;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;

/**
 * WASAPI 音频循环体：采集事件调用 {@link #captureWake()}，渲染事件调用 {@link #renderWake()}。只在音频线程上用；零分配、不加锁、不打日志
 * （计数器是 volatile int，别的线程读）。
 *
 * <ol>
 *   <li>把采集端所有包读进 {@link FloatRing}（{@link WasapiFormat#toFloat} 取所选声道；SILENT 包写 0）；</li>
 *   <li>可写帧数：独占 = 缓冲帧数；共享 = 补到水位 {@link #sharedTarget}（一个周期 + 1.5 ms），即 min(缓冲 − padding, 水位 − padding)；</li>
 *   <li>{@link RingRender} 取那么多帧（硬裁剪 + 取数闸门 + 漂移纠正 + 去爆音），交给 {@link RealtimeProcessor}；</li>
 *   <li>软限幅后 {@link WasapiFormat#fromFloat} 转成设备格式，GetBuffer → 拷贝 → ReleaseBuffer。</li>
 * </ol>
 * 返回 S_OK 或第一个失败的 HRESULT（调用者据此判断断开 / 出错）。
 *
 * <p><b>什么算 glitch（真的丢了/坏了音频）</b>，{@link #glitches()} 只数这些：
 * <ul>
 *   <li>DATA_DISCONTINUITY 出现在<b>非 SILENT</b> 包上，且上一个包也是非 SILENT（设备在持续送数据时丢了采集数据）；</li>
 *   <li>驱动给的包比采集缓冲还大（只用了前一段）；</li>
 *   <li>环形缓冲写满（采集数据被丢掉）；</li>
 *   <li>渲染 GetBuffer 返回 AUDCLNT_E_BUFFER_TOO_LARGE（这次没写）。</li>
 * </ul>
 * 不算 glitch、单独统计的：SILENT 包上的 DATA_DISCONTINUITY（设备报告"空闲、没东西可送"，例如虚拟麦克风没有音频源时；
 * 没有音频丢失）；从 SILENT 转到有数据的第一包上的 DATA_DISCONTINUITY（开始流动，不是中途丢失）；开始后第一包的标志。
 * 欠载（{@link #underruns()}）另算，并按原因拆开（见 {@link Stats}）。
 *
 * <p>诊断计数器（{@link #stats()}）都是音频线程写的原始类型字段，不分配；{@code System.nanoTime()} 记唤醒间隔。
 * 别的线程最好在音频线程 join 之后读（运行中读只是近似值）。
 */
final class WasapiDuplex {
    /** 探针提示里"健康"的欠载上限：总数不超过这么多，或每分钟不超过这么多。 */
    static final int HEALTHY_UNDERRUNS = 10, HEALTHY_UNDERRUNS_PER_MIN = 6;
    /** 共享渲染水位余量（秒）。 */
    static final double SHARED_MARGIN_S = 0.0015;
    /** 共享水位的衰减间隔：这么久没饿过，水位降一个余量。 */
    static final long TARGET_DECAY_NS = 60_000_000_000L;
    /** 采集开始 / 恢复时的淡入（秒）：独占打开时设备第一包里常有一个尖峰。 */
    static final double CAPTURE_FADE_S = 0.020;
    /**
     * 独占采集开始后的静音保持（秒），在 20 ms 淡入之前：实测 JAM BUDDY 独占采集开始后约 0.7 s 的固定长度瞬态
     * （(1e-2, 0.5] 约 32 900 个样本、(1e-4, 1e-2] 约 78 000 个，10/15/30 s 的运行都一样；rawMax ≈ 0.082 @ 15 ms），
     * 只靠 20 ms 淡入会漏出约 0.071。共享采集默认 0（协调者裁定；共享路径没见到同样的瞬态）。
     * 只把吉他信号（处理器输入）静音；原始证据（直方图、启动峰值）照常记。后端按采集模式用 {@link #captureHold} 设置。
     */
    static final double EXCLUSIVE_CAPTURE_HOLD_S = 0.8;
    /** 平滑积压（延迟估算用）的时间常数（秒）。 */
    static final double BACKLOG_TAU_S = 1.0;
    /** 启动峰值桶：开始后的前 2 秒，每 100 ms 一个桶（原始采集、处理器输入各一组）。 */
    static final int STARTUP_BUCKETS = 20;
    static final double STARTUP_BUCKET_S = 0.1;
    /** 一次唤醒最多读多少个采集包（防止驱动异常时死循环）。 */
    static final int MAX_PACKETS_PER_WAKE = 64;

    private final WasapiApi.Capture cap;
    private final WasapiApi.Render ren;
    private final WasapiApi.Client renClient;
    private final WasapiFormat.Format capFmt, renFmt;
    private final int channel;
    private final boolean exclusive;
    private final int capBufferFrames, renBufferFrames;
    private final int renPeriodFrames;
    private final int renMargin;
    /** 共享渲染水位（帧）：引擎饿过一次就抬高一个余量，最多到缓冲。 */
    private int renTarget;
    private final int renTarget0;
    /** 水位衰减用的时钟（测试可替换；{@code System::nanoTime} 方法引用只创建一次，热路径不分配）。 */
    private java.util.function.LongSupplier clock = System::nanoTime;
    private long lastStarveNs;
    /** 上次衰减的时刻（0 = 从没衰减过）。 */
    private long lastDecayNs;
    /** 水位下限：衰减后 60 秒内又饿 = 衰减前那一档是必需的，锁住；只在新建 WasapiDuplex（流重启）时复位。 */
    private int renFloor;
    private final int capFadeFrames;
    private int capFadePos;
    /** 静音保持（帧，采集开始 / 恢复后）；holdPos = 已经过的采集帧（含 SILENT 包）。 */
    private int holdFrames, holdPos;
    /** 平滑积压（帧）：渲染唤醒时 EMA 更新；&lt; 0 = 还没有样本。别的线程读（volatile）。 */
    private volatile double backlogAvg = -1;
    private final double backlogAlpha;
    /** 启动峰值桶（预分配）：原始采集（淡入、保持之前）、处理器输入；帧计数从开始 / 恢复算起。 */
    private final float[] startRaw = new float[STARTUP_BUCKETS], startProc = new float[STARTUP_BUCKETS];
    private final int bucketFrames, startupFrames;
    private int startRawPos, startProcPos;
    private int inIo;
    /**
     * 给 RingRender 的额外余量（帧）：采集、渲染周期相同但时钟不同时，渲染时看到的积压每隔一段时间（相位滑过一个周期）
     * 整包地跳一次；RingRender 的漂移纠正有死区 max(32, frames/4)，只纠到死区边上。没有这点余量，下一次跳变就会欠载。
     * 只加在 WASAPI 这里（CoreAudio 不变）。约 1 ms。
     */
    private final int ringMargin;

    private final FloatRing ring;
    private final RingRender render;
    private final byte[] capBytes, renBytes;
    private final ByteBuffer capBB, renBB;
    private final float[] capTmp, mono;
    private final float[] gains = new float[2];
    private volatile RealtimeProcessor processor;

    private boolean seenPacket, gotSinceRender, lastSilent;
    // ---- 诊断计数器（只有音频线程写；见 stats()）
    private long firstWakeNs, lastWakeNs, capFrames;
    private int capPkts, silentPkts, discPkts, idleDiscPkts, resumeDiscPkts, tsErrPkts, pktMin = Integer.MAX_VALUE, pktMax;
    private int discGlitches, oversizeGlitches, tooLargeGlitches;
    private int urEmpty, urShort, urPriming;
    private int padMin = Integer.MAX_VALUE, padMax = -1;
    /** 共享渲染唤醒时 padding 已经是 0 的次数（引擎把我们写的全取走了 = 设备那边欠载）。 */
    private volatile int renStarved;
    private final WakeTimer capTimer = new WakeTimer(), renTimer = new WakeTimer();
    private final long lateRenNs;
    private int lateRenWakes, urAfterLate;
    // ---- 输入证据（采集转换后的样本，即进环形缓冲的值）
    private float inMax;
    private long inMaxFrame, inMaxNs, inSamples, inNonZero;
    private int inMaxPkt, inMaxFlags;
    private final long[] inHist = new long[HIST_EDGES.length + 1];
    private final byte[] firstBytes = new byte[8];
    private int firstBytesLen, firstNonSilentPkt = -1, firstNonSilentFlags;
    /** |x| 直方图分界：0 | (0, 1e-4] | (1e-4, 1e-2] | (1e-2, 0.5] | > 0.5。 */
    static final float[] HIST_EDGES = {0f, 1e-4f, 1e-2f, 0.5f};
    private volatile int glitches, underruns, drops, renderWakesWithoutCapture, overflows;
    private volatile float outPeak;

    WasapiDuplex(WasapiApi.Capture cap, WasapiApi.Render ren, WasapiApi.Client renClient,
                 WasapiFormat.Format capFmt, WasapiFormat.Format renFmt, int channel, boolean exclusive,
                 int capPeriodFrames, int capBufferFrames, int renPeriodFrames, int renBufferFrames) {
        this.cap = cap;
        this.ren = ren;
        this.renClient = renClient;
        this.capFmt = capFmt;
        this.renFmt = renFmt;
        this.channel = Math.max(0, Math.min(channel, capFmt.channels() - 1));
        this.exclusive = exclusive;
        this.capBufferFrames = Math.max(1, capBufferFrames);
        this.renBufferFrames = Math.max(1, renBufferFrames);
        this.renPeriodFrames = Math.max(1, renPeriodFrames);
        this.inIo = Math.max(1, capPeriodFrames);
        this.renMargin = sharedMargin(renFmt.rate());
        this.renTarget = sharedTarget(this.renPeriodFrames, this.renBufferFrames, renFmt.rate());
        this.renTarget0 = this.renTarget;
        this.renFloor = this.renTarget0;
        this.lastStarveNs = clock.getAsLong();
        this.capFadeFrames = Math.max(1, (int) Math.round(capFmt.rate() * CAPTURE_FADE_S));
        this.ringMargin = Math.max(32, this.renPeriodFrames / 4) + 16;
        int maxIo = Math.max(this.capBufferFrames, this.renBufferFrames);
        ring = new FloatRing(Math.max(8192, 8 * maxIo));
        render = new RingRender(capFmt.rate(), this.renBufferFrames);
        capBytes = new byte[this.capBufferFrames * capFmt.frameBytes()];
        renBytes = new byte[this.renBufferFrames * renFmt.frameBytes()];
        capBB = ByteBuffer.wrap(capBytes);
        renBB = ByteBuffer.wrap(renBytes);
        capTmp = new float[this.capBufferFrames];
        mono = new float[this.renBufferFrames];
        lateRenNs = (long) (1.5e9 * this.renPeriodFrames / Math.max(1, renFmt.rate()));
        backlogAlpha = backlogAlpha(this.renPeriodFrames, renFmt.rate());
        bucketFrames = Math.max(1, (int) Math.round(capFmt.rate() * STARTUP_BUCKET_S));
        startupFrames = bucketFrames * STARTUP_BUCKETS;
    }

    /** 采集开始后的静音保持（帧）；打开后、开始前由后端设置（独占采集 {@link #EXCLUSIVE_CAPTURE_HOLD_S}，共享 0）。 */
    void captureHold(int frames) { holdFrames = Math.max(0, frames); }

    int captureHoldFrames() { return holdFrames; }

    void processor(RealtimeProcessor p) { processor = p; }

    /** 采集事件：把设备缓冲里的包全部读走（独占采集缓冲只有一个周期，必须在自己的事件上读，不能等渲染）。 */
    int captureWake() {
        wake(capTimer);
        return drainCapture();
    }

    /** 渲染事件：先顺手读一次采集（可能刚好有新包），再写一块输出。 */
    int renderWake() {
        wake(renTimer);
        int hr = drainCapture();
        if (hr < 0) return hr;
        if (!gotSinceRender) renderWakesWithoutCapture++;
        else renderWakesWithoutCapture = 0;
        gotSinceRender = false;
        int n;
        if (exclusive) n = renBufferFrames;
        else {
            hr = renClient.currentPadding();
            if (hr < 0) return hr;
            int pad = renClient.paddingFrames();
            if (pad < padMin) padMin = pad;
            if (pad > padMax) padMax = pad;
            if (pad == 0) {   // 引擎把我们写的全取走了（多半已经饿了一次）：记下来，水位抬高一个余量
                renStarved++;
                long now = clock.getAsLong();
                if (renTarget < renBufferFrames) renTarget = Math.min(renBufferFrames, renTarget + renMargin);
                // 刚衰减完 60 秒内就又饿：衰减前那一档是必需的，锁成下限（否则每分钟 衰减→饿→抬高 地循环）
                if (lastDecayNs != 0 && now - lastDecayNs < TARGET_DECAY_NS) renFloor = Math.max(renFloor, renTarget);
                lastStarveNs = now;
            } else if (renTarget > renFloor) {   // 慢衰减：连续 60 秒没饿过，降回一个余量（不低于下限）
                long now = clock.getAsLong();
                if (now - lastStarveNs >= TARGET_DECAY_NS) {
                    renTarget = Math.max(renFloor, renTarget - renMargin);
                    lastStarveNs = now;
                    lastDecayNs = now;
                }
            }
            // 只补到水位：min(空闲, 水位 − padding)，不是整个空闲（那会让排队一直是整个缓冲）
            n = Math.min(renBufferFrames - pad, renTarget - pad);
        }
        if (n <= 0) return S_OK;
        if (n > renBufferFrames) n = renBufferFrames;
        int avail = ring.available(), u0 = render.underruns();
        render.render(ring, mono, n, inIo + ringMargin, renPeriodFrames);
        // 平滑积压：渲染之后还留在环形缓冲里的（要再等至少一次渲染的那部分）；原始类型运算，不分配
        double ba = backlogAvg, bx = ring.available();
        backlogAvg = ba < 0 ? bx : ema(ba, bx, backlogAlpha);
        if (render.underruns() != u0) {
            if (renTimer.lastD > lateRenNs) urAfterLate++;   // 这次渲染唤醒来晚了（> 1.5 个周期）
            if (avail == 0) urEmpty++;            // 采集环形缓冲是空的
            else if (avail < n) urShort++;        // 有数据，但渲染这次要的比现有的多
            else urPriming++;                     // 够这一块，但取数闸门在欠载后重新攒余量（输入块 + 输出块）
        }
        underruns = render.underruns();
        drops = render.drops();
        if (startProcPos < startupFrames) startProcPos = startupPeaks(startProc, startProcPos, mono, 0, n);
        RealtimeProcessor p = processor;
        float gl = 0f, gr = 0f;
        if (p != null) {
            gains[0] = gains[1] = 1f;   // 处理器没设置增益时按 1
            p.process(mono, n, gains);
            gl = gains[0];
            gr = gains[1];
        }   // 没有处理器（启动/停止的瞬间）：输出静音，不能把未处理的原始信号放出去
        // 软限幅（同 CoreAudio）：先按较大的增益限幅，另一声道按比例缩小
        float g = Math.max(Math.abs(gl), Math.abs(gr));
        float pk = outPeak;
        if (g > 0f) {
            for (int i = 0; i < n; i++) {
                float v = PcmCodec.softLimit(mono[i] * g);
                mono[i] = v;
                float a = Math.abs(v);
                if (a > pk) pk = a;
            }
            gl /= g;
            gr /= g;
        }
        outPeak = pk;
        hr = ren.getBuffer(n);
        if (hr == AUDCLNT_E_BUFFER_TOO_LARGE) {   // 唤醒和设备差了一点：这次不写，下次补上（计一次 glitch，不当错误）
            glitches++;
            tooLargeGlitches++;
            return S_OK;
        }
        if (hr < 0) return hr;
        WasapiFormat.fromFloat(mono, gl, gr, renBB, 0, renFmt, n);
        ren.write(renBytes, n * renFmt.frameBytes());
        hr = ren.releaseBuffer(n, 0);
        return hr < 0 ? hr : S_OK;
    }

    private int drainCapture() {
        boolean got = false;
        for (int k = 0; k < MAX_PACKETS_PER_WAKE; k++) {
            int hr = cap.getNextPacketSize();
            if (hr < 0) return hr;
            if (cap.nextPacketFrames() == 0) break;
            hr = cap.getBuffer();
            if (hr < 0) return hr;
            if (hr == AUDCLNT_S_BUFFER_EMPTY) break;
            int f = cap.frames();
            int flags = cap.flags();
            int use = Math.min(f, capBufferFrames);
            if (use < f) { glitches++; oversizeGlitches++; }   // 驱动给的包比缓冲还大：只用前面一段
            boolean silent = (flags & AUDCLNT_BUFFERFLAGS_SILENT) != 0;
            boolean disc = (flags & AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY) != 0;
            capPkts++;
            capFrames += f;
            if (f < pktMin) pktMin = f;
            if (f > pktMax) pktMax = f;
            if (silent) silentPkts++;
            if (disc) discPkts++;
            if ((flags & AUDCLNT_BUFFERFLAGS_TIMESTAMP_ERROR) != 0) tsErrPkts++;
            if (silent) {
                for (int i = 0; i < use; i++) capTmp[i] = 0f;
            } else {
                cap.copy(capBytes, use * capFmt.frameBytes());
                WasapiFormat.toFloat(capBB, 0, capFmt, channel, capTmp, use);
                if (firstNonSilentPkt < 0) {
                    firstNonSilentPkt = capPkts - 1;   // 0 起
                    firstNonSilentFlags = flags;
                    firstBytesLen = Math.min(firstBytes.length, use * capFmt.frameBytes());
                    System.arraycopy(capBytes, 0, firstBytes, 0, firstBytesLen);
                }
            }
            inputEvidence(capTmp, use, flags);   // 原始值（保持、淡入之前）
            if (startRawPos < startupFrames) startRawPos = startupPeaks(startRaw, startRawPos, capTmp, 0, use);
            int from = 0;
            if (holdPos < holdFrames) {   // 静音保持：开头的瞬态不进效果链
                from = Math.min(use, holdFrames - holdPos);
                for (int i = 0; i < from; i++) capTmp[i] = 0f;
                holdPos += from;
            }
            if (!silent && capFadePos < capFadeFrames && from < use) captureFade(from, use);
            if (disc && seenPacket) {   // 开始后第一包的不连续标志是正常的
                if (silent) idleDiscPkts++;               // 设备报告空闲：没有音频丢失
                else if (lastSilent) resumeDiscPkts++;    // 从空闲开始流动
                else { glitches++; discGlitches++; }      // 持续送数据时丢了采集数据：真 glitch
            }
            seenPacket = true;
            lastSilent = silent;
            int w = ring.write(capTmp, use);
            if (w < use) overflows++;
            if (use > inIo) inIo = use;
            hr = cap.releaseBuffer(f);
            if (hr < 0) return hr;
            got = true;
        }
        if (got) gotSinceRender = true;
        return S_OK;
    }

    /**
     * 采集淡入：开始 / 恢复后的前 {@value #CAPTURE_FADE_S} 秒有数据的样本线性从 0 升到 1（设备第一包里的尖峰不进效果链）。
     * 走完之后不再碰样本（与没有淡入时逐位相同）。零分配。
     */
    private void captureFade(int from, int n) {
        int m = Math.min(n - from, capFadeFrames - capFadePos);
        float inv = 1f / capFadeFrames;
        for (int i = 0; i < m; i++) capTmp[from + i] *= (capFadePos + i) * inv;
        capFadePos += m;
    }

    /** 启动峰值桶：x[from, n) 是从 pos 帧开始的样本；只在窗口内做原始类型比较。返回新的 pos。 */
    private int startupPeaks(float[] buckets, int pos, float[] x, int from, int n) {
        for (int i = from; i < n && pos < startupFrames; i++, pos++) {
            float a = Math.abs(x[i]);
            int b = pos / bucketFrames;
            if (a > buckets[b]) buckets[b] = a;
        }
        return pos;
    }

    /** 恢复播放前（音频线程上）：丢掉环形缓冲里的旧数据，采集重新淡入。 */
    void clearBacklog() {
        ring.clear();
        // 启动峰值桶从恢复那一刻重新算（终审 M5）；原始类型填充，不分配
        java.util.Arrays.fill(startRaw, 0f);
        java.util.Arrays.fill(startProc, 0f);
        startRawPos = 0;
        startProcPos = 0;
        capFadePos = 0;
        holdPos = 0;
        backlogAvg = -1;
        seenPacket = false;
        lastSilent = false;
        gotSinceRender = false;
        renderWakesWithoutCapture = 0;
    }

    int backlog() { return ring.available(); }

    /** 平滑积压（帧，EMA，时间常数约 {@value #BACKLOG_TAU_S} s）；还没渲染过时是瞬时值。延迟估算用它。 */
    double backlogAvg() {
        double a = backlogAvg;
        return a < 0 ? ring.available() : a;
    }

    /** 每次渲染唤醒的 EMA 系数：一次唤醒 ≈ 一个渲染周期，所以 α = 周期 / (采样率 × τ)，不超过 1。 */
    static double backlogAlpha(int period, int rate) {
        return Math.min(1.0, Math.max(1, period) / (Math.max(1, rate) * BACKLOG_TAU_S));
    }

    static double ema(double avg, double x, double a) { return avg + a * (x - avg); }

    /** 启动峰值桶的副本（监视线程，分配）。 */
    float[] startupRawPeaks() { return startRaw.clone(); }
    float[] startupProcPeaks() { return startProc.clone(); }
    int glitches() { return glitches + overflows; }
    int underruns() { return underruns; }
    int drops() { return drops; }
    int renderStarved() { return renStarved; }
    int driftDrops() { return render.driftDrops(); }
    int driftDups() { return render.driftDups(); }
    /** 连续多少次渲染唤醒之间没有任何采集数据（采集卡住的判据）。 */
    int renderWakesWithoutCapture() { return renderWakesWithoutCapture; }

    /**
     * 等事件超时后探测一次（拔掉设备时事件往往直接不来了）：渲染 GetCurrentPadding、采集 GetNextPacketSize，
     * 任何一个返回 AUDCLNT_E_DEVICE_INVALIDATED / AUDCLNT_E_RESOURCES_INVALIDATED（{@link WasapiIds#deviceGone}）就返回它，否则 S_OK。
     */
    int probe() {
        int hr = renClient.currentPadding();
        if (deviceGone(hr)) return hr;
        hr = cap.getNextPacketSize();
        if (deviceGone(hr)) return hr;
        return S_OK;
    }
    int inIo() { return inIo; }

    private void wake(WakeTimer t) {
        long now = System.nanoTime();
        if (firstWakeNs == 0) firstWakeNs = now;
        lastWakeNs = now;
        t.tick(now);
        if (t == renTimer && t.lastD > lateRenNs) lateRenWakes++;
    }

    /** 采集样本证据：最大值在哪、非零比例、直方图。零分配。 */
    private void inputEvidence(float[] x, int n, int flags) {
        for (int i = 0; i < n; i++) {
            float a = Math.abs(x[i]);
            if (a != 0f) inNonZero++;
            int b = 0;
            while (b < HIST_EDGES.length && a > HIST_EDGES[b]) b++;
            inHist[b]++;
            if (a > inMax) {
                inMax = a;
                inMaxFrame = inSamples + i;
                inMaxNs = lastWakeNs - firstWakeNs;
                inMaxPkt = capPkts - 1;
                inMaxFlags = flags;
            }
        }
        inSamples += n;
    }

    /** 一种事件的唤醒间隔（ns）：最小 / 最大 / 总和 / 个数。零分配。 */
    static final class WakeTimer {
        long last, lastD, min = Long.MAX_VALUE, max, sum;
        int n;

        void tick(long now) {
            if (last != 0) {
                long d = now - last;
                lastD = d;
                if (d < min) min = d;
                if (d > max) max = d;
                sum += d;
                n++;
            }
            last = now;
        }

        double minMs() { return n == 0 ? 0 : min / 1e6; }
        double avgMs() { return n == 0 ? 0 : sum / 1e6 / n; }
        double maxMs() { return n == 0 ? 0 : max / 1e6; }
    }

    /** 诊断快照（在音频线程之外调用，会分配）。 */
    Stats stats() {
        Stats s = new Stats();
        s.wallNs = lastWakeNs - firstWakeNs;
        s.capRate = capFmt.rate();
        s.capFrames = capFrames;
        s.capPackets = capPkts;
        s.silentPackets = silentPkts;
        s.discPackets = discPkts;
        s.idleDiscPackets = idleDiscPkts;
        s.resumeDiscPackets = resumeDiscPkts;
        s.tsErrPackets = tsErrPkts;
        s.pktMin = capPkts == 0 ? 0 : pktMin;
        s.pktMax = pktMax;
        s.discGlitches = discGlitches;
        s.oversizeGlitches = oversizeGlitches;
        s.tooLargeGlitches = tooLargeGlitches;
        s.overflows = overflows;
        s.urEmpty = urEmpty;
        s.urShort = urShort;
        s.urPriming = urPriming;
        s.exclusiveRender = exclusive;
        s.padMin = padMax < 0 ? -1 : padMin;
        s.padMax = padMax;
        s.renBufferFrames = renBufferFrames;
        s.renderStarved = renStarved;
        s.renderTarget = renderTarget();
        s.renderFloor = renderFloor();
        s.cap = new double[]{capTimer.minMs(), capTimer.avgMs(), capTimer.maxMs(), capTimer.n};
        s.ren = new double[]{renTimer.minMs(), renTimer.avgMs(), renTimer.maxMs(), renTimer.n};
        s.lateRenWakes = lateRenWakes;
        s.urAfterLate = urAfterLate;
        s.lateRenMs = lateRenNs / 1e6;
        s.inMax = inMax;
        s.startupRawPeaks = startRaw.clone();
        s.startupProcPeaks = startProc.clone();
        s.captureHoldFrames = holdFrames;
        s.inMaxFrame = inMaxFrame;
        s.inMaxMs = inMaxNs / 1e6;
        s.inMaxPkt = inMaxPkt;
        s.inMaxFlags = inMaxFlags;
        s.inSamples = inSamples;
        s.inNonZero = inNonZero;
        s.inHist = inHist.clone();
        s.firstBytes = java.util.Arrays.copyOf(firstBytes, firstBytesLen);
        s.firstNonSilentPkt = firstNonSilentPkt;
        s.firstNonSilentFlags = firstNonSilentFlags;
        s.capFormat = capFmt.kind() + "/" + capFmt.channels() + "ch/" + capFmt.rate() + " ch" + channel;
        return s;
    }

    /** {@link #stats()} 的结果。欠载按原因：环形缓冲空 / 现有数据少于渲染要的 / 闸门重新攒余量。 */
    static final class Stats {
        long wallNs, capFrames;
        int capRate, capPackets, silentPackets, discPackets, idleDiscPackets, resumeDiscPackets, tsErrPackets, pktMin, pktMax;
        int discGlitches, oversizeGlitches, tooLargeGlitches, overflows, urEmpty, urShort, urPriming;
        int padMin, padMax, renBufferFrames, renderStarved, renderTarget, renderFloor;
        boolean exclusiveRender;
        int lateRenWakes, urAfterLate, inMaxPkt, inMaxFlags, firstNonSilentPkt, firstNonSilentFlags;
        double lateRenMs, inMaxMs;
        float inMax;
        /** 开始后前 2 秒每 100 ms 的峰值：原始采集 / 处理器输入。 */
        float[] startupRawPeaks, startupProcPeaks;
        int captureHoldFrames;
        long inMaxFrame, inSamples, inNonZero;
        long[] inHist;
        byte[] firstBytes;
        String capFormat;

        double nonZeroFraction() { return inSamples == 0 ? 0 : (double) inNonZero / inSamples; }
        /** 唤醒间隔 {min, avg, max ms, 间隔个数}。 */
        double[] cap, ren;

        double expectedFrames() { return wallNs / 1e9 * capRate; }
        double deliveredRatio() { double e = expectedFrames(); return e <= 0 ? 0 : capFrames / e; }
        double avgPacket() { return capPackets == 0 ? 0 : (double) capFrames / capPackets; }
        int realGlitches() { return discGlitches + oversizeGlitches + tooLargeGlitches + overflows; }
        /**
         * 三类之和。与 {@link WasapiDuplex#underruns()} 恒等：两者在同一次渲染唤醒里一起更新（RingRender 一次 render 最多欠载一次）。
         * 探针以前看到 "underruns=0 但 ringEmpty=5 gatePriming=2"，是因为 PROBE 快照在流出错、循环体被拆掉后读到了 null（全 0），
         * 不是计数本身不一致；现在 PROBE / JSON / DIAG 都在 join 之后读同一个循环体（终审 W2）。
         */
        int underruns() { return urEmpty + urShort + urPriming; }

        /** 一行解读：先看采集有没有在送数据，再看欠载是谁的原因。 */
        String hint() {
            List<String> h = new ArrayList<>();
            double ratio = deliveredRatio();
            if (capPackets == 0) h.add("capture delivered no packets -> source device not streaming");
            else if (ratio < 0.9) h.add(String.format(Locale.ROOT, "capture delivered %.0f%% of expected frames -> source device not streaming steadily", ratio * 100));
            else if (ratio > 1.1) h.add(String.format(Locale.ROOT, "capture delivered %.0f%% of expected frames -> device clock/rate mismatch", ratio * 100));
            else h.add(String.format(Locale.ROOT, "capture delivered %.0f%% of expected frames (steady)", ratio * 100));
            if (capPackets > 0 && silentPackets * 2 > capPackets)
                h.add(String.format(Locale.ROOT, "%.0f%% of packets SILENT -> device idle (no audio flowing into it)", 100.0 * silentPackets / capPackets));
            if (idleDiscPackets + resumeDiscPackets > 0 && discGlitches == 0)
                h.add("all discontinuities are idle/resume reports, not lost audio");
            else if (discGlitches > 0)
                h.add(discGlitches + " discontinuities while streaming -> audio was dropped (loop too slow or driver)");
            int u = underruns();
            double perMin = wallNs <= 0 ? u : u * 60e9 / wallNs;
            // 采集送够了、欠载只有几个（多半是启动时闸门攒余量 / 头几个包）：健康，不按"问题"报
            boolean healthy = u > 0 && realGlitches() == 0 && ratio >= 0.99 && ratio <= 1.1 && (u <= HEALTHY_UNDERRUNS || perMin <= HEALTHY_UNDERRUNS_PER_MIN);
            if (healthy) {
                h.add(String.format(Locale.ROOT, "healthy: %d underruns (%.1f/min; ringEmpty=%d renderWantsMore=%d gatePriming=%d) "
                        + "with full capture delivery -> start-up/occasional, not a problem", u, perMin, urEmpty, urShort, urPriming));
            } else if (u > 0) {
                if (urEmpty >= urShort && urEmpty >= urPriming) h.add("underruns mostly ring-empty -> capture not delivering in time");
                else if (urShort >= urPriming) h.add("underruns mostly render-wants-more -> render asks for more per wake than capture supplies (period/buffer mismatch in our loop)");
                else h.add("underruns mostly gate re-priming -> cascades after an initial underrun");
            }
            if (u == 0 && realGlitches() == 0) h.add("no real glitches or underruns");
            if (renderStarved > 0) h.add(renderStarved + " shared render wakes found the device queue empty -> fill target raised to " + renderTarget);
            if (!healthy && u > 0 && urAfterLate * 2 >= u) h.add(urAfterLate + "/" + u + " underruns came right after a late render wake (> "
                    + String.format(Locale.ROOT, "%.1f", lateRenMs) + " ms) -> scheduling, not capture");
            if (inMax > 0.5f) {
                long big = inHist == null ? 0 : inHist[inHist.length - 1];
                if (inMaxMs < 200 && (big <= 64 || big * 1000 < inSamples))
                    h.add(String.format(Locale.ROOT, "input peak %.3f at %.0f ms (frame %d), only %d samples > 0.5 -> start-up transient from the device",
                            inMax, inMaxMs, inMaxFrame, big));
                else
                    h.add(String.format(Locale.ROOT, "input peak %.3f at %.0f ms with %d samples > 0.5 -> sustained loud input (signal, hum or a format bug)",
                            inMax, inMaxMs, big));
            }
            return String.join("; ", h);
        }
    }
    int ringMargin() { return ringMargin; }

    void clockForTest(java.util.function.LongSupplier c) { clock = c; lastStarveNs = c.getAsLong(); }

    /** 共享渲染水位的余量：1.5 ms（48 kHz 时 72 帧），至少 16 帧。 */
    static int sharedMargin(int rate) { return Math.max(16, (int) Math.round(rate * SHARED_MARGIN_S)); }

    /**
     * 共享渲染每次写到的水位（padding 目标）：一个周期 + {@link #sharedMargin}，不超过缓冲。
     * 引擎每个周期取走一个周期，所以唤醒时 padding ≈ 余量；填满整个缓冲只会多排队（缓冲 − 周期）帧。
     */
    static int sharedTarget(int period, int buffer, int rate) {
        int b = Math.max(1, buffer);
        return Math.min(b, Math.max(1, period) + sharedMargin(rate));
    }

    /** 当前的共享渲染水位（独占：整个缓冲）。 */
    int renderTarget() { return exclusive ? renBufferFrames : renTarget; }

    /** 共享渲染水位的下限（衰减不会低于它；独占：整个缓冲）。 */
    int renderFloor() { return exclusive ? renBufferFrames : renFloor; }

    /** 读并清零输出峰值（监视线程用；竞争最多丢一个峰值，无所谓）。 */
    float takeOutPeak() {
        float p = outPeak;
        outPeak = 0f;
        return p;
    }
}
