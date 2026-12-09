package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 假时钟、事件驱动的模拟：采集设备按自己的时钟每 capPeriod 帧产生一个包，放进只有 capBuffer 帧的设备缓冲
 * （没读走的旧包被覆盖，下一个包带 DATA_DISCONTINUITY）；采集事件、渲染事件各自按时钟触发，和真循环一样
 * 采集事件 → {@link WasapiDuplex#captureWake}，渲染事件 → {@link WasapiDuplex#renderWake}。
 * 可以给渲染唤醒加抖动、给整个音频线程加一段停顿。检查：不丢采集包、积压不增长不越界、输出没有硬切、循环零分配。
 */
class WasapiDuplexSimTest {
    private static final int RATE = 48000;
    private static final double FREQ = 440, AMP = 0.5;

    /** 采集设备：capBuffer 帧的缓冲，按包覆盖。 */
    static final class SimCapture implements WasapiApi.Capture {
        final WasapiFormat.Format fmt = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, RATE, 2);
        final int period, capacityPackets;
        final byte[] pkt;
        final ByteBuffer bb;
        long produced, read;
        boolean lost, inBuffer;
        long lostPackets;

        SimCapture(int period, int capBuffer) {
            this.period = period;
            this.capacityPackets = Math.max(1, capBuffer / period);
            pkt = new byte[period * 8];
            bb = ByteBuffer.wrap(pkt).order(ByteOrder.LITTLE_ENDIAN);
        }

        /** 设备时钟走到 n 个包。 */
        void produceUpTo(long n) {
            while (produced < n) {
                produced++;
                if (produced - read > capacityPackets) {   // 覆盖最旧的
                    read = produced - capacityPackets;
                    lost = true;
                    lostPackets++;
                }
            }
        }

        /** GetNextPacketSize 的返回值（测试：设备失效）。 */
        int nextHr = S_OK;
        @Override public int getNextPacketSize() { return nextHr; }
        @Override public int nextPacketFrames() { return produced > read ? period : 0; }
        @Override public int getBuffer() {
            if (produced <= read) return AUDCLNT_S_BUFFER_EMPTY;
            long s0 = read * period;
            for (int i = 0; i < period; i++) {
                float v = (float) (AMP * Math.sin(2 * Math.PI * FREQ * (s0 + i) / RATE));
                bb.putFloat(i * 8, v);
                bb.putFloat(i * 8 + 4, -v);
            }
            inBuffer = true;
            return S_OK;
        }
        @Override public int frames() { return period; }
        @Override public int flags() {
            int f = lost ? AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY : 0;
            return f;
        }
        @Override public void copy(byte[] dst, int bytes) { System.arraycopy(pkt, 0, dst, 0, bytes); }
        @Override public int releaseBuffer(int frames) {
            if (!inBuffer) return 0x88890009; // AUDCLNT_E_OUT_OF_ORDER
            inBuffer = false;
            lost = false;
            read++;
            return S_OK;
        }
        @Override public boolean isDirect() { return true; }
        @Override public void release() {}
    }

    /** 渲染：收下写入的数据，逐样本检查声道 0 的跳变。tooLargeOnce：下一次 GetBuffer 返回 BUFFER_TOO_LARGE。 */
    static final class SimRender implements WasapiApi.Render {
        final byte[] buf;
        final ByteBuffer bb;
        int requested;
        float prev, maxJump;
        long frames, checkFrom;
        boolean tooLargeOnce;
        /** 共享模式的引擎模型：写进来的帧加到它的 padding 上（null = 不跟踪）。 */
        SimClient client;

        SimRender(int maxFrames) {
            buf = new byte[maxFrames * 4 * 2];
            bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        }

        @Override public int getBuffer(int n) {
            if (tooLargeOnce) { tooLargeOnce = false; return AUDCLNT_E_BUFFER_TOO_LARGE; }
            requested = n;
            return S_OK;
        }
        @Override public void write(byte[] src, int bytes) { System.arraycopy(src, 0, buf, 0, bytes); }
        @Override public int releaseBuffer(int n, int flags) {
            if (n != requested) return 0x88890006;
            if (client != null) client.written(n);
            for (int i = 0; i < n; i++) {
                float v = bb.getFloat(i * 8);
                if (frames >= checkFrom) {
                    float d = Math.abs(v - prev);
                    if (d > maxJump) maxJump = d;
                }
                prev = v;
                frames++;
            }
            return S_OK;
        }
        @Override public boolean isDirect() { return true; }
        @Override public void release() {}
    }

    /**
     * 渲染端 IAudioClient。两种用法：固定 padding（老测试）；或共享引擎模型：每个引擎周期消耗 period 帧
     * （不够就记一次"饿了"），写入的帧加到 padding 上。
     */
    static final class SimClient implements WasapiApi.Client {
        int padding;
        final int enginePeriod;
        long passes;
        int starvedPasses, maxAfterWrite = -1, minAfterWrite = Integer.MAX_VALUE;
        boolean trackWrites;
        SimClient(int padding) { this(padding, 0); }
        SimClient(int padding, int enginePeriod) { this.padding = padding; this.enginePeriod = enginePeriod; }
        /** 引擎走到第 n 个周期。 */
        void engineUpTo(long n) {
            while (passes < n) {
                if (padding < enginePeriod) starvedPasses++;
                padding = Math.max(0, padding - enginePeriod);
                passes++;
            }
        }
        void written(int n) {
            if (enginePeriod == 0) return;
            padding += n;
            if (trackWrites) {
                if (padding > maxAfterWrite) maxAfterWrite = padding;
                if (padding < minAfterWrite) minAfterWrite = padding;
            }
        }
        /** GetCurrentPadding 的返回值（测试：设备失效）。 */
        int paddingHr = S_OK;
        @Override public int currentPadding() { return paddingHr; }
        @Override public int paddingFrames() { return padding; }
        @Override public boolean hasClient3() { return false; }
        @Override public int isFormatSupportedExclusive(byte[] f) { throw new UnsupportedOperationException(); }
        @Override public ComResult<MixFormat> mixFormat() { throw new UnsupportedOperationException(); }
        @Override public ComResult<AudioClient.DevicePeriod> devicePeriod() { throw new UnsupportedOperationException(); }
        @Override public ComResult<AudioClient.EnginePeriod> sharedModeEnginePeriod(byte[] f) { throw new UnsupportedOperationException(); }
        @Override public ComResult<Integer> currentSharedModeEnginePeriod() { throw new UnsupportedOperationException(); }
        @Override public int initialize(int a, int b, long c, long d, byte[] f) { throw new UnsupportedOperationException(); }
        @Override public int initializeSharedAudioStream(int a, int b, byte[] f) { throw new UnsupportedOperationException(); }
        @Override public ComResult<Integer> bufferSize() { throw new UnsupportedOperationException(); }
        @Override public ComResult<Long> streamLatency() { throw new UnsupportedOperationException(); }
        @Override public int setEventHandle(long h) { throw new UnsupportedOperationException(); }
        @Override public int start() { throw new UnsupportedOperationException(); }
        @Override public int stop() { throw new UnsupportedOperationException(); }
        @Override public int reset() { throw new UnsupportedOperationException(); }
        @Override public ComResult<WasapiApi.Capture> captureClient(int m) { throw new UnsupportedOperationException(); }
        @Override public ComResult<WasapiApi.Render> renderClient(int m) { throw new UnsupportedOperationException(); }
        @Override public boolean isDirect() { return true; }
        @Override public void release() {}
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    /** 一次模拟的结果。 */
    record Result(long lostPackets, int glitches, int maxBacklog, double meanFirst, double meanLast, float maxJump,
                  int underrunsAfterWarm, int underruns, long renderedFrames, long allocated, int io, int renPeriod,
                  int starvedPasses, int maxPadAfterWrite, int minPadAfterWrite, double meanPadAtWake) {}

    /**
     * @param capDrift  采集时钟偏差（+ = 快）
     * @param renDrift  渲染时钟偏差
     * @param jitterMs  渲染唤醒最多晚这么多毫秒（确定性伪随机）
     * @param pauseAtS  在这一秒让整个音频线程停 pauseMs 毫秒（<0 = 不停）
     */
    static Result simulate(int capPeriod, int capBuffer, boolean renExclusive, int renPeriod, double capDrift, double renDrift,
                           double jitterMs, double pauseAtS, double pauseMs, double seconds) {
        return simulate(capPeriod, capBuffer, renExclusive, renPeriod, renExclusive ? renPeriod : 2 * renPeriod,
                capDrift, renDrift, jitterMs, pauseAtS, pauseMs, seconds);
    }

    /** 共享渲染时 renBuffer 可以给成设备实际的（例如 1056）；引擎每周期消耗 renPeriod 帧。 */
    static Result simulate(int capPeriod, int capBuffer, boolean renExclusive, int renPeriod, int renBuffer, double capDrift,
                           double renDrift, double jitterMs, double pauseAtS, double pauseMs, double seconds) {
        SimCapture cap = new SimCapture(capPeriod, capBuffer);
        SimRender ren = new SimRender(renBuffer);
        // 共享：开始时预填到后端要的水位（{@link WasapiDuplex#sharedTarget}）
        SimClient client = renExclusive ? new SimClient(0)
                : new SimClient(WasapiDuplex.sharedTarget(renPeriod, renBuffer, RATE), renPeriod);
        if (!renExclusive) ren.client = client;
        WasapiFormat.Format renFmt = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, RATE, 2);
        WasapiDuplex d = new WasapiDuplex(cap, ren, client, cap.fmt, renFmt, 0, renExclusive,
                capPeriod, capBuffer, renPeriod, renBuffer);
        d.processor((buf, n, g) -> { g[0] = 1f; g[1] = 1f; });
        ren.checkFrom = RATE;   // 第一秒（启动淡入）之后开始检查跳变

        double capDt = capPeriod / (RATE * (1 + capDrift)), renDt = renPeriod / (RATE * (1 + renDrift));
        double pauseFrom = pauseAtS, pauseTo = pauseAtS + pauseMs / 1000.0;
        java.util.SplittableRandom rnd = new java.util.SplittableRandom(42);
        long kc = 0, kr = 0;
        double nextCap = capDt, nextRen = renDt + rnd.nextDouble() * jitterMs / 1000.0;
        double warm = 2.0, minute = 60.0;
        int maxBacklog = 0, underrunsAfterWarm = -1;
        long sumFirst = 0, nFirst = 0, sumLast = 0, nLast = 0;
        long allocBefore = -1, allocAfter = -1, renderWakes = 0, padSum = 0, padN = 0;
        while (true) {
            boolean capFirst = nextCap <= nextRen;
            double t = capFirst ? nextCap : nextRen;
            if (t > seconds) break;
            double tp = (pauseFrom >= 0 && t >= pauseFrom && t < pauseTo) ? pauseTo : t;   // 线程停着：到停顿结束才处理
            cap.produceUpTo((long) Math.floor(tp / capDt + 1e-9));   // 浮点：第 k 个采集事件时设备正好产生了第 k 个包
            int hr;
            if (capFirst) {
                hr = d.captureWake();
                kc++;
                nextCap = (kc + 1) * capDt;
            } else {
                if (renderWakes == 20_000) allocBefore = allocated();
                if (!renExclusive) {
                    client.engineUpTo((long) Math.floor(tp / renDt + 1e-9));   // 引擎按自己的时钟消耗
                    if (t > warm) { client.trackWrites = true; padSum += client.padding; padN++; }
                }
                hr = d.renderWake();
                if (renderWakes == 40_000) allocAfter = allocated();
                renderWakes++;
                kr++;
                nextRen = (kr + 1) * renDt + rnd.nextDouble() * jitterMs / 1000.0;
                if (t > warm) {
                    if (underrunsAfterWarm < 0) underrunsAfterWarm = d.underruns();
                    int b = d.backlog();
                    if (b > maxBacklog) maxBacklog = b;
                    if (t < warm + minute) { sumFirst += b; nFirst++; }
                    if (t >= seconds - minute) { sumLast += b; nLast++; }
                }
            }
            if (hr != S_OK) fail("wake failed at t=" + t + ": " + WasapiIds.name(hr));   // 不在热路径里拼字符串
        }
        return new Result(cap.lostPackets, d.glitches(), maxBacklog, nFirst == 0 ? 0 : (double) sumFirst / nFirst,
                nLast == 0 ? 0 : (double) sumLast / nLast, ren.maxJump, underrunsAfterWarm, d.underruns(), ren.frames,
                allocAfter - allocBefore, Math.max(capPeriod, renPeriod), renPeriod, client.starvedPasses,
                client.maxAfterWrite, client.minAfterWrite, padN == 0 ? -1 : (double) padSum / padN);
    }

    private static final double NATURAL = AMP * 2 * Math.PI * FREQ / RATE;   // 正弦相邻样本的最大差

    private static void assertClean(Result r, double seconds) {
        assertEquals(0, r.lostPackets(), "capture packets overwritten");
        assertEquals(0, r.glitches(), "glitches");
        assertTrue(r.maxBacklog() <= 2 * r.io() + r.renPeriod(), "backlog " + r.maxBacklog());
        assertTrue(r.maxJump() < 3 * NATURAL, "hard cut: max jump " + r.maxJump() + " (natural " + NATURAL + ")");
        assertEquals(r.underrunsAfterWarm(), r.underruns(), "no underruns after warm-up");
        assertTrue(r.renderedFrames() > (seconds - 1) * RATE, "rendered " + r.renderedFrames());
    }

    /** 10 分钟、两边时钟差 ±0.01%：积压不增长、不丢包、不硬切、零分配。 */
    @ParameterizedTest(name = "cap={0}/{1} renExclusive={2} ren={3} drift={4}")
    @CsvSource({"128, 128, true, 144, 0.0001", "144, 144, true, 144, -0.0001",
            "480, 960, false, 128, 0.0001", "480, 960, false, 480, -0.0001"})
    void tenMinutesOfDriftNeitherGrowsNorCuts(int capPeriod, int capBuffer, boolean renExclusive, int renPeriod, double drift) {
        Result r = simulate(capPeriod, capBuffer, renExclusive, renPeriod, drift, 0, 0, -1, 0, 600);
        assertClean(r, 600);
        assertTrue(Math.abs(r.meanLast() - r.meanFirst()) < 160,
                "backlog drifted: first-minute mean " + r.meanFirst() + " last-minute mean " + r.meanLast());
        // 每次唤醒哪怕分配一个最小对象（16 B）就是 20000 次 × 16 B = 320 KB；≤ 4 KB 只容得下 JIT / 运行时的一次性分配
        assertTrue(r.allocated() >= 0 && r.allocated() <= 4096, "loop allocated " + r.allocated() + " bytes over 20000 render wakes");
    }

    /**
     * 终审 #2：共享渲染只填到"一个周期 + 一点余量"，不填满整个缓冲（硬件上 1056 帧的缓冲曾让排队多出 ~11 ms）。
     * 引擎每周期消耗一个周期：10 分钟（含时钟漂移）里写完后的水位一直在目标附近、引擎一次没饿、环形缓冲没有欠载。
     */
    @ParameterizedTest(name = "cap={0}/{1} ren={2}/{3} drift={4}")
    @CsvSource({"480, 960, 480, 1056, 0.0001", "480, 960, 480, 1056, -0.0001", "480, 960, 480, 960, 0.0001",
            "128, 256, 128, 256, -0.0001", "144, 144, 480, 1056, 0.0001"})
    void sharedRenderFillStaysNearOnePeriodForTenMinutes(int capPeriod, int capBuffer, int renPeriod, int renBuffer, double drift) {
        Result r = simulate(capPeriod, capBuffer, false, renPeriod, renBuffer, drift, 0, 0, -1, 0, 600);
        assertClean(r, 600);
        int margin = (int) Math.round(RATE * 0.002);   // 余量不超过 2 ms
        assertEquals(0, r.starvedPasses(), "shared engine starved");
        assertTrue(r.maxPadAfterWrite() <= renPeriod + margin, "fill level " + r.maxPadAfterWrite() + " > period + 2 ms");
        assertTrue(r.minPadAfterWrite() >= renPeriod, "fill level " + r.minPadAfterWrite() + " < one period");
        assertTrue(r.meanPadAtWake() <= margin, "padding at wake " + r.meanPadAtWake());
        assertTrue(r.allocated() >= 0 && r.allocated() <= 4096, "loop allocated " + r.allocated() + " bytes");
    }

    /** 终审 #2：引擎有一次多消耗（padding 见底）→ 记一次"饿了"，并把目标水位抬高一点（不超过缓冲）。 */
    @Test
    void starvedSharedEngineIsCountedAndRaisesTheTarget() {
        SimCapture cap = new SimCapture(480, 960);
        SimRender ren = new SimRender(1056);
        SimClient client = new SimClient(0, 480);
        ren.client = client;
        WasapiDuplex d = new WasapiDuplex(cap, ren, client, cap.fmt, WasapiFormat.of(WasapiFormat.Kind.FLOAT32, RATE, 2), 0, false,
                480, 960, 480, 1056);
        int t0 = d.renderTarget();
        assertEquals(WasapiDuplex.sharedTarget(480, 1056, RATE), t0);
        assertEquals(S_OK, d.renderWake());   // padding 0：饿了
        assertEquals(1, d.stats().renderStarved);
        assertTrue(d.renderTarget() > t0 && d.renderTarget() <= 1056, "target " + d.renderTarget());
        assertEquals(d.renderTarget(), client.padding, "filled up to the raised target");
        client.engineUpTo(1);
        assertEquals(S_OK, d.renderWake());   // padding > 0：正常
        assertEquals(1, d.stats().renderStarved);
    }

    private static WasapiDuplex sharedDuplex(SimClient client) {
        SimCapture cap = new SimCapture(480, 960);
        SimRender ren = new SimRender(1056);
        ren.client = client;
        return new WasapiDuplex(cap, ren, client, cap.fmt, WasapiFormat.of(WasapiFormat.Kind.FLOAT32, RATE, 2), 0, false,
                480, 960, 480, 1056);
    }

    /** 一次卡顿抬高水位，之后每 60 秒无饥饿降回一个余量（不低于初始水位）。 */
    @Test
    void sharedTargetDecaysBackAfterACleanMinute() {
        SimClient client = new SimClient(0, 480);
        WasapiDuplex d = sharedDuplex(client);
        long[] now = {1_000_000_000L};
        d.clockForTest(() -> now[0]);
        int init = d.renderTarget(), margin = WasapiDuplex.sharedMargin(RATE);
        assertEquals(S_OK, d.renderWake());   // padding 0：饿了
        assertEquals(init + margin, d.renderTarget());
        client.padding = 300;
        now[0] += 59_000_000_000L;
        assertEquals(S_OK, d.renderWake());
        assertEquals(init + margin, d.renderTarget(), "not yet 60 s");
        now[0] += 2_000_000_000L;
        client.padding = 300;
        assertEquals(S_OK, d.renderWake());
        assertEquals(init, d.renderTarget(), "decayed one margin");
        for (int i = 0; i < 5; i++) {
            now[0] += 120_000_000_000L;
            client.padding = 300;
            assertEquals(S_OK, d.renderWake());
            assertEquals(init, d.renderTarget(), "never below the initial target");
        }
        assertEquals(1, d.stats().renderStarved);
    }

    /** 反复的卡顿：水位有界（初始 ≤ 水位 ≤ 缓冲），60 秒内再饿不会衰减，也不震荡出界。 */
    @Test
    void repeatedHitchesStayBoundedAndDoNotDecayWhileStarving() {
        SimClient client = new SimClient(0, 480);
        WasapiDuplex d = sharedDuplex(client);
        long[] now = {1_000_000_000L};
        d.clockForTest(() -> now[0]);
        int init = d.renderTarget(), margin = WasapiDuplex.sharedMargin(RATE);
        // 每 30 秒一次卡顿：从不衰减，一路抬到缓冲上限为止
        int prev = init;
        for (int i = 0; i < 40; i++) {
            client.padding = 0;
            assertEquals(S_OK, d.renderWake());
            int t = d.renderTarget();
            assertTrue(t >= prev && t <= 1056, "target " + t);
            prev = t;
            now[0] += 30_000_000_000L;
            client.padding = 300;
            assertEquals(S_OK, d.renderWake());
            assertEquals(prev, d.renderTarget(), "no decay inside 60 s");
            now[0] += 1_000_000_000L;
        }
        assertEquals(1056, d.renderTarget(), "capped at the buffer");
    }

    /** 衰减后 60 秒内又饿：衰减前那一档是必需的，锁成下限；之后干净多久都不再衰减（不再锯齿）。 */
    @Test
    void starvationRightAfterADecayLatchesTheFloor() {
        SimClient client = new SimClient(0, 480);
        WasapiDuplex d = sharedDuplex(client);
        long[] now = {1_000_000_000L};
        d.clockForTest(() -> now[0]);
        int init = d.renderTarget(), margin = WasapiDuplex.sharedMargin(RATE);
        assertEquals(init, d.renderFloor());
        d.renderWake();   // 饿：init + margin
        now[0] += 61_000_000_000L;
        client.padding = 300;
        d.renderWake();
        assertEquals(init, d.renderTarget(), "decayed");
        now[0] += 29_000_000_000L;
        client.padding = 0;
        d.renderWake();   // 衰减后 29 秒又饿
        assertEquals(init + margin, d.renderTarget());
        assertEquals(init + margin, d.renderFloor(), "latched");
        for (int i = 0; i < 5; i++) {
            now[0] += 61_000_000_000L;
            client.padding = 300;
            d.renderWake();
            assertEquals(init + margin, d.renderTarget(), "no further decay");
        }
        assertEquals(init + margin, d.renderFloor());
        assertEquals(2, d.stats().renderStarved);
    }

    /** 与衰减无关的单次卡顿（距上次衰减 > 60 秒）不锁：衰减照旧。 */
    @Test
    void anUnrelatedHitchLongAfterADecayDoesNotLatch() {
        SimClient client = new SimClient(0, 480);
        WasapiDuplex d = sharedDuplex(client);
        long[] now = {1_000_000_000L};
        d.clockForTest(() -> now[0]);
        int init = d.renderTarget(), margin = WasapiDuplex.sharedMargin(RATE);
        for (int i = 0; i < 5; i++) {
            client.padding = 0;
            d.renderWake();
            assertEquals(init + margin, d.renderTarget());
            now[0] += 61_000_000_000L;
            client.padding = 300;
            d.renderWake();
            assertEquals(init, d.renderTarget(), "decayed");
            assertEquals(init, d.renderFloor(), "not latched");
            now[0] += 120_000_000_000L;   // 下一次卡顿离上次衰减很久
        }
    }

    /** 独占：水位 = 整个缓冲，下限也是，不受影响。 */
    @Test
    void exclusiveTargetAndFloorAreTheWholeBuffer() {
        SimCapture cap = new SimCapture(144, 144);
        SimRender ren = new SimRender(144);
        WasapiDuplex d = new WasapiDuplex(cap, ren, new SimClient(0), cap.fmt,
                WasapiFormat.of(WasapiFormat.Kind.FLOAT32, RATE, 2), 0, true, 144, 144, 144, 144);
        assertEquals(144, d.renderTarget());
        assertEquals(144, d.renderFloor());
        d.renderWake();
        assertEquals(144, d.renderTarget());
        assertEquals(144, d.renderFloor());
    }

    /** C1：独占采集 128 帧（缓冲 = 1 个周期）对独占渲染 144 帧：采集事件上就读，一个包都不丢。 */
    @Test
    void exclusiveCapture128AgainstRender144LosesNothing() {
        Result r = simulate(128, 128, true, 144, 0, 0, 0, -1, 0, 60);
        assertClean(r, 60);
    }

    /** C1：渲染唤醒抖动（最多晚 2 ms，比采集周期还小）不影响采集。 */
    @Test
    void renderWakeJitterDoesNotLoseCapture() {
        Result r = simulate(128, 128, true, 144, 0.00005, 0, 2.0, -1, 0, 60);
        assertEquals(0, r.lostPackets());
        assertEquals(0, r.glitches());
    }

    /** C1：音频线程停 5 ms：共享低延迟采集（缓冲 2 个周期 × 128 = 5.3 ms）不丢。 */
    @Test
    void fiveMillisecondPauseWithTwoPeriodCaptureBufferLosesNothing() {
        Result r = simulate(128, 256, true, 144, 0, 0, 0, 10.0, 5.0, 30);
        assertEquals(0, r.lostPackets());
        assertEquals(0, r.glitches());
    }

    /** 独占采集缓冲只有 1 个周期时，停 5 ms 必然丢（物理上存不下）：要被计成 glitch，而且不硬切。 */
    @Test
    void lossThatCannotBeAvoidedIsCountedAndDeclicked() {
        Result r = simulate(128, 128, true, 144, 0, 0, 0, 10.0, 5.0, 30);
        assertTrue(r.lostPackets() > 0);
        assertTrue(r.glitches() > 0, "overwritten capture data shows up as a glitch");
    }

    /** M1：独占渲染 GetBuffer 偶尔 BUFFER_TOO_LARGE：跳过这一次 + 计一次 glitch，不是错误。 */
    @Test
    void bufferTooLargeSkipsTheWakeAndCountsAGlitch() {
        SimCapture cap = new SimCapture(144, 144);
        SimRender ren = new SimRender(144);
        WasapiDuplex d = new WasapiDuplex(cap, ren, new SimClient(0), cap.fmt,
                WasapiFormat.of(WasapiFormat.Kind.FLOAT32, RATE, 2), 0, true, 144, 144, 144, 144);
        ren.tooLargeOnce = true;
        assertEquals(S_OK, d.renderWake());
        assertEquals(1, d.glitches());
        assertEquals(S_OK, d.renderWake());
        assertEquals(1, d.glitches());
    }
}
