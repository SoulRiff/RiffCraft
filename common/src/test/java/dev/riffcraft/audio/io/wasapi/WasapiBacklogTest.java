package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.wasapi.WasapiDuplexSimTest.SimCapture;
import dev.riffcraft.audio.io.wasapi.WasapiDuplexSimTest.SimClient;
import dev.riffcraft.audio.io.wasapi.WasapiDuplexSimTest.SimRender;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 延迟估算里的环形缓冲积压用平滑值（渲染唤醒时更新的 EMA，时间常数约 1 秒），不用瞬时快照：
 * 采集事件被驱动合并（iVCam：平均 7.75 ms 一次、周期 3 ms）时瞬时积压按整包跳，两次同样的运行估算差了两个周期（20 ms）。
 */
class WasapiBacklogTest {
    private static final int RATE = 48000, P = 144;   // 3 ms 独占

    private static WasapiFormat.Format fmt() { return WasapiFormat.of(WasapiFormat.Kind.FLOAT32, RATE, 2); }

    /** 时间常数：每个渲染周期一个样本，阶跃输入在 1 秒（rate/period 次唤醒）后走完 1 − 1/e ≈ 63%。 */
    @Test
    void emaHasAboutOneSecondTimeConstant() {
        double a = WasapiDuplex.backlogAlpha(P, RATE);
        assertEquals(P / (RATE * WasapiDuplex.BACKLOG_TAU_S), a, 1e-12);
        double avg = 0;
        int wakesPerSecond = RATE / P;
        for (int i = 0; i < wakesPerSecond; i++) avg = WasapiDuplex.ema(avg, 1000, a);
        assertEquals(1000 * (1 - Math.exp(-1)), avg, 15);
        for (int i = 0; i < 4 * wakesPerSecond; i++) avg = WasapiDuplex.ema(avg, 1000, a);
        assertEquals(1000, avg, 10);
        assertEquals(1.0, WasapiDuplex.backlogAlpha(RATE * 10, RATE), 1e-12, "alpha capped at 1");
    }

    /** 采集事件合并的模拟：设备每 3 ms 出一个包，但事件 8 ms 才来一次（一次交 2~3 个包）；渲染每 3 ms。 */
    private static final class Bursty {
        final SimCapture cap = new SimCapture(P, 4 * P);
        final SimRender ren = new SimRender(P);
        final WasapiDuplex d = new WasapiDuplex(cap, ren, new SimClient(0), cap.fmt, fmt(), 0, true, P, 4 * P, P, P);
        final double dt = (double) P / RATE, capEvery = 0.008;
        long kr, kc;

        Bursty() { d.processor((b, n, g) -> { g[0] = g[1] = 1f; }); }

        /** 走到 t 秒；每次唤醒后回调。 */
        void runTo(double seconds, Runnable afterWake) {
            while (true) {
                double tr = (kr + 1) * dt, tc = (kc + 1) * capEvery;
                double t = Math.min(tr, tc);
                if (t > seconds) return;
                int hr;
                if (tc <= tr) {
                    cap.produceUpTo((long) Math.floor(t / dt + 1e-9));   // 这次事件把攒下的包一起交出来
                    hr = d.captureWake();
                    kc++;
                } else {
                    hr = d.renderWake();
                    kr++;
                }
                if (hr != S_OK) fail("wake failed");
                if (afterWake != null) afterWake.run();
            }
        }
    }

    private static WasapiBackend.Info info() {
        PeriodPlan plan = new PeriodPlan(WasapiMode.EXCLUSIVE, RATE, P, P, 30000);
        return new WasapiBackend.Info(WasapiMode.EXCLUSIVE, WasapiMode.EXCLUSIVE, new ModeChain(true, false), new ModeChain(true, false),
                fmt(), fmt(), plan, plan, P, P, 10000, 10000, "in", "out", "");
    }

    /** latency()：合并的采集让瞬时积压跳两个多周期，平滑后的估算在 2 秒里摆动不到一个周期的一半。 */
    @Test
    void jitteryBacklogDoesNotSwingTheLatencyEstimateByWholePeriods() {
        Bursty s = new Bursty();
        s.runTo(3.0, null);   // 预热：EMA 收敛（3 个时间常数）
        WasapiBackend.Info i = info();
        double[] inst = {Double.MAX_VALUE, -1}, est = {Double.MAX_VALUE, -1};
        s.runTo(5.0, () -> {
            int b = s.d.backlog();
            inst[0] = Math.min(inst[0], b);
            inst[1] = Math.max(inst[1], b);
            double ms = WasapiBackend.estimate(i, s.d).totalMs();
            est[0] = Math.min(est[0], ms);
            est[1] = Math.max(est[1], ms);
        });
        double periodMs = P * 1000.0 / RATE;
        assertTrue(inst[1] - inst[0] >= 2 * P, "the simulation must actually be bursty: instant backlog " + inst[0] + ".." + inst[1]);
        assertTrue(est[1] - est[0] < 0.5 * periodMs, "estimate swung " + est[0] + ".." + est[1] + " ms");
        // 平滑值落在瞬时值的范围里（不是凭空的数）
        assertTrue(s.d.backlogAvg() >= inst[0] && s.d.backlogAvg() <= inst[1], "avg " + s.d.backlogAvg());
    }

    /** 恢复播放（clearBacklog）后平滑值重新从第一次渲染的积压开始，不带着暂停前的旧值。 */
    @Test
    void clearBacklogRestartsTheAverage() {
        Bursty s = new Bursty();
        s.runTo(2.0, null);
        s.d.clearBacklog();
        assertEquals(0.0, s.d.backlogAvg(), 1e-9);
    }

    /** EMA 更新不分配（只有原始类型运算）。 */
    @Test
    void renderWakeWithTheEmaDoesNotAllocate() {
        Bursty s = new Bursty();
        s.runTo(2.0, null);
        var mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long a0 = mx.getCurrentThreadAllocatedBytes();
        s.runTo(62.0, null);   // 20000 次渲染唤醒
        long a = mx.getCurrentThreadAllocatedBytes() - a0;
        assertTrue(a >= 0 && a <= 4096, "allocated " + a);
    }

    /** 启动峰值桶：前 2 秒每 100 ms 一个（原始采集、处理器输入），预分配；2 秒以后的信号不进桶。 */
    @Test
    void startupPeakBucketsCoverTheFirstTwoSeconds() {
        Bursty s = new Bursty();
        s.runTo(3.0, null);
        WasapiDuplex.Stats st = s.d.stats();
        assertEquals(WasapiDuplex.STARTUP_BUCKETS, st.startupRawPeaks.length);
        assertEquals(WasapiDuplex.STARTUP_BUCKETS, st.startupProcPeaks.length);
        for (int b = 0; b < 20; b++) {
            assertTrue(st.startupRawPeaks[b] > 0.45f && st.startupRawPeaks[b] <= 0.5f + 1e-6f, "raw bucket " + b + " " + st.startupRawPeaks[b]);
            if (b >= 1) assertTrue(st.startupProcPeaks[b] > 0.45f, "proc bucket " + b + " " + st.startupProcPeaks[b]);
        }
        assertTrue(st.startupProcPeaks[0] < st.startupRawPeaks[0] + 1e-6f, "processor input is faded in");
    }

    /** 终审 W1：超时探测（渲染 GetCurrentPadding / 采集 GetNextPacketSize）把 RESOURCES_INVALIDATED 当成设备没了，和 DEVICE_INVALIDATED 一样。 */
    @Test
    void timeoutProbeTreatsResourcesInvalidatedAsGone() {
        for (int hr : new int[]{AUDCLNT_E_DEVICE_INVALIDATED, AUDCLNT_E_RESOURCES_INVALIDATED}) {
            SimCapture cap = new SimCapture(P, 4 * P);
            SimClient cl = new SimClient(0);
            WasapiDuplex d = new WasapiDuplex(cap, new SimRender(P), cl, cap.fmt, fmt(), 0, true, P, 4 * P, P, P);
            assertEquals(S_OK, d.probe());
            cl.paddingHr = hr;
            assertEquals(hr, d.probe(), "render side " + name(hr));
            cl.paddingHr = S_OK;
            cap.nextHr = hr;
            assertEquals(hr, d.probe(), "capture side " + name(hr));
            cap.nextHr = 0x88890001;   // NOT_INITIALIZED：不是"没了"
            assertEquals(S_OK, d.probe());
        }
    }

    /** 终审 M5：恢复播放（clearBacklog）后启动峰值桶从恢复那一刻重新算，不留暂停前的值，也不因为位置已满而不再记录。 */
    @Test
    void startupPeakBucketsCountFromResume() {
        Bursty s = new Bursty();
        s.runTo(3.0, null);
        s.d.clearBacklog();
        s.runTo(3.15, null);   // 恢复后 150 ms：只有前两个桶有数据
        float[] raw = s.d.startupRawPeaks(), proc = s.d.startupProcPeaks();
        assertTrue(raw[0] > 0.45f, "raw bucket 0 after resume " + raw[0]);
        for (int b = 2; b < WasapiDuplex.STARTUP_BUCKETS; b++) {
            assertEquals(0f, raw[b], "raw bucket " + b + " still holds the pre-pause peak");
            assertEquals(0f, proc[b], "proc bucket " + b + " still holds the pre-pause peak");
        }
        assertTrue(proc[0] < raw[0] + 1e-6f, "processor input fades in again after resume");
    }

    /**
     * 静音保持（独占采集开头约 0.7 s 的瞬态）：保持期内处理器输入全是 0，之后按 20 ms 淡入爬升到全幅；
     * 原始证据照记；整个过程不分配。
     */
    @Test
    void captureHoldMutesTheProcessorInputThenRampsWithoutAllocating() {
        Bursty s = new Bursty();
        int hold = (int) Math.round(RATE * WasapiDuplex.EXCLUSIVE_CAPTURE_HOLD_S);
        s.d.captureHold(hold);
        assertEquals(38400, hold);
        float[] seen = new float[3 * RATE];
        int[] pos = {0};
        s.d.processor((b, n, g) -> {
            for (int i = 0; i < n && pos[0] < seen.length; i++) seen[pos[0]++] = b[i];
            g[0] = g[1] = 1f;
        });
        var mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long a0 = mx.getCurrentThreadAllocatedBytes();
        s.runTo(2.5, null);
        long alloc = mx.getCurrentThreadAllocatedBytes() - a0;
        assertTrue(alloc >= 0 && alloc <= 4096, "allocated " + alloc);
        // 处理器输入第 i 帧来自采集第 ≤ i 帧（中间只有排队）：前 hold 帧一定全是 0
        for (int i = 0; i < hold; i++) assertEquals(0f, seen[i], "frame " + i + " inside the hold");
        int first = hold;
        while (first < pos[0] && seen[first] == 0f) first++;
        assertTrue(first < hold + RATE / 10, "signal resumes shortly after the hold: first non-zero at " + first);
        float early = 0, late = 0;
        int fade = (int) Math.round(RATE * WasapiDuplex.CAPTURE_FADE_S);
        for (int i = first; i < first + fade / 4; i++) early = Math.max(early, Math.abs(seen[i]));
        for (int i = first + 2 * fade; i < first + 4 * fade; i++) late = Math.max(late, Math.abs(seen[i]));
        assertTrue(early < 0.2f, "ramp starts low: " + early);
        assertTrue(late > 0.45f, "full level after the fade: " + late);
        // 原始桶照常记到瞬态（这里是正弦），处理器桶在保持期里是 0
        float[] raw = s.d.startupRawPeaks(), proc = s.d.startupProcPeaks();
        assertTrue(raw[0] > 0.45f && raw[5] > 0.45f);
        assertEquals(0f, proc[0]);
        assertEquals(0f, proc[6]);   // 600~700 ms：还在 800 ms 保持期里
        assertTrue(proc[12] > 0.45f, "after the hold: " + proc[12]);
    }

    /** 默认（共享 / 直接构造）不保持：与以前逐位相同。 */
    @Test
    void noHoldByDefault() {
        Bursty s = new Bursty();
        assertEquals(0, s.d.captureHoldFrames());
    }
}
