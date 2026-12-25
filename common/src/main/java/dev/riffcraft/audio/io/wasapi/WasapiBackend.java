package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.DeviceNames;
import dev.riffcraft.audio.io.LatencyEstimate;
import dev.riffcraft.audio.io.RealtimeProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;

/**
 * Windows 低延迟后端（WASAPI，事件驱动）。
 *
 * <h2>线程</h2>
 * 一个专用音频线程 {@value #THREAD_NAME} 拥有全部 COM 对象：它 CoInitializeEx(MTA)、加入 MMCSS "Pro Audio"、
 * 打开设备、跑循环（WaitForMultipleObjects{采集事件, 渲染事件} → {@link WasapiDuplex#captureWake} /
 * {@link WasapiDuplex#renderWake}），结束时自己 Stop → Release → CloseHandle → 退出 MMCSS → CoUninitialize。
 * 别的线程（引擎线程）只发命令（open / pause / resume / close）并等应答，从不碰 COM 对象，所以没有跨线程 Release。
 * 关闭时 join 有上限：超时就记 WARN 并把对象留给音频线程（它从卡住的调用里回来后自己释放）。
 *
 * <h2>模式（每侧独立）</h2>
 * 先开渲染（它决定采样率：共享模式下就是混音采样率），再开采集（按渲染的采样率）。每侧各走一条 {@link ModeChain}：
 * 独占 → 共享低延迟 → 共享。渲染只有在输出设备是明确选的、而且不是 Minecraft 正在用的那个设备时才试独占
 * （否则独占会把游戏自己的声音挤掉）。两侧都独占时先试共同周期 max(采集最小, 渲染最小, 块)。
 *
 * <h2>暂停（暂存）</h2>
 * 有一侧独占：暂停时 Stop 并释放全部设备对象（声卡让给别的程序），恢复时重新打开。都是共享：只 Stop，
 * 恢复时 Reset → 预填静音 → Start。暂停时摘掉处理器，恢复后由调用者重新 {@link #start}。
 *
 * <p>所有原生操作经 {@link WasapiApi}，测试里换成假实现。
 */
public final class WasapiBackend implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    public static final String THREAD_NAME = "RiffCraft-WASAPI";
    static final String MMCSS_TASK = "Pro Audio";
    static final int EVENT_TIMEOUT_MS = 2000;
    /** AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY（普通共享模式下采样率与另一侧不同时用）。 */
    static final int AUTOCONVERT_FLAGS = 0x80000000 | 0x08000000;
    /** 一侧的事件一直在来、另一侧多久没动静算卡住。 */
    static final int STALL_MS = 2000;
    private static final WasapiMode[] MODES = {WasapiMode.EXCLUSIVE, WasapiMode.SHARED_LOW, WasapiMode.SHARED};

    public enum Health { OK, STALLED, DISCONNECTED, ERROR }

    /** 打开 / 恢复失败（消息里有每一级模式失败的原因）。hang = 音频线程没在时限内应答（驱动卡死之类）。 */
    public static final class WasapiException extends Exception {
        private final boolean hang;
        public WasapiException(String message) { this(message, false); }
        public WasapiException(String message, boolean hang) { super(message); this.hang = hang; }
        public boolean hang() { return hang; }
    }

    /**
     * @param minecraftDevice Minecraft 声音设置里的输出设备（"" = 系统默认）；渲染不在这个设备上独占
     * @param strictNames     设定的设备名找不到时失败，而不是改用系统默认（断开后重开用）
     */
    public record Options(String input, String output, int blockFrames, int channel, boolean exclusive,
                          String minecraftDevice, boolean strictNames) {}

    private final WasapiApi api;
    private final long ackTimeoutMs, joinTimeoutMs;

    private volatile Options opts = new Options("", "", 128, 0, true, "", false);
    /** 模式链从哪一级开始（之前的级别记为"跳过"）。只有 {@link WasapiProbe} 改它；游戏里总是 EXCLUSIVE。 */
    private volatile WasapiMode firstMode = WasapiMode.EXCLUSIVE;
    /** 看门狗锁定写进模式链的原因（{@link WasapiNotice#categorize} 认它）。 */
    public static final String UNSTABLE_REASON =
            "exclusive unstable on this device (glitch watchdog; use Retry WASAPI to try exclusive again)";
    private volatile java.util.Set<String> lockoutKeys = java.util.Set.of();
    private volatile double exclusiveHoldS = WasapiDuplex.EXCLUSIVE_CAPTURE_HOLD_S;
    // 看门狗（只在监视线程上）
    private ExclusiveWatchdog wd;
    private WasapiDuplex wdFor;
    private RenderRateCheck rateCheck;
    /** 仅测试：假绑定层没有真时钟，用合成时刻喂看门狗时关掉。 */
    boolean renderRateCheckForTest = true;
    private volatile SlowRender slowRender;
    /** 输出设备名 → 独占渲染周期下限（ms）：上次用更短的周期时声卡取得太慢（{@link RenderRateCheck}）。 */
    private volatile Map<String, Integer> renderFloorsMs = Map.of();
    private long wdStart;
    private volatile WatchdogTrip trip;

    // 线程与命令
    private static final int REQ_RUN = 0, REQ_PAUSE = 1, REQ_RESUME = 2, REQ_CLOSE = 3;
    private volatile Thread thread;
    private final Semaphore cmd = new Semaphore(0), ack = new Semaphore(0);
    private volatile int request = REQ_RUN;
    private volatile boolean loopRun;
    private volatile String ackError;
    private volatile boolean ackTimedOut, joinTimedOut, opened, closed;

    // 只在音频线程里改
    private Stream s;

    // 给别的线程读的快照
    private volatile Info info;
    private volatile WasapiDuplex duplex;
    private volatile RealtimeProcessor processor;
    private volatile Health health = Health.OK;
    /** 渲染独占、Minecraft 跟随默认设备，而 eMultimedia 默认设备变成了这个渲染设备（音频线程约每秒查一次）。 */
    private volatile boolean defaultConflict;
    /** 默认设备检查的间隔。 */
    static final long DEFAULT_CHECK_NS = 1_000_000_000L;
    private volatile int lastHr;

    /** 打开成功后的不可变描述。 */
    record Info(WasapiMode capMode, WasapiMode renMode, ModeChain capChain, ModeChain renChain,
                WasapiFormat.Format capFmt, WasapiFormat.Format renFmt, PeriodPlan capPlan, PeriodPlan renPlan,
                int capBuffer, int renBuffer, long capLatHns, long renLatHns, String inName, String outName, String warning) {}

    /** 一套打开中的流（只在音频线程里访问）。 */
    private static final class Stream {
        ModeChain capChain, renChain;
        WasapiApi.Device capDev, renDev;
        String inName = "", outName = "", warning = "";
        MixFormat capMix, renMix;
        AudioClient.DevicePeriod capDevPeriod, renDevPeriod;
        WasapiApi.Client capClient, renClient;
        WasapiApi.Capture capture;
        WasapiApi.Render render;
        long capEvent, renEvent;
        boolean capStarted, renStarted;
        WasapiMode capMode, renMode;
        WasapiFormat.Format capFmt, renFmt;
        PeriodPlan capPlan, renPlan;
        int capBuffer, renBuffer;
        long capLat, renLat;
        /** 渲染端点 id；Minecraft 跟随系统默认设备（minecraftDevice 为空或找不到）。 */
        String renDevId;
        boolean mcFollowsDefault;
        /** 打开时建的枚举器：留到 teardown（和设备同寿命），独占渲染时每秒查默认设备复用它。 */
        WasapiApi.Enumerator en;

        boolean anyExclusive() { return capMode == WasapiMode.EXCLUSIVE || renMode == WasapiMode.EXCLUSIVE; }
    }

    public WasapiBackend(WasapiApi api) { this(api, 10_000, 3_000); }

    public WasapiBackend(WasapiApi api, long ackTimeoutMs, long joinTimeoutMs) {
        this.api = api;
        this.ackTimeoutMs = ackTimeoutMs;
        this.joinTimeoutMs = joinTimeoutMs;
    }

    /** 真实绑定（64 位 Windows）。 */
    public static WasapiBackend createNative() { return new WasapiBackend(new NativeWasapiApi()); }

    public static boolean platformSupported() { return WasapiNative.isSupportedPlatform(); }

    // ================================================================ 控制（引擎线程）

    /** 简便写法：Minecraft 用系统默认设备、名字找不到时改用默认。 */
    public void open(String inputDevice, String outputDevice, int blockFrames, int channel, boolean exclusiveEnabled)
            throws WasapiException {
        open(new Options(inputDevice, outputDevice, blockFrames, channel, exclusiveEnabled, "", false));
    }

    /**
     * 在音频线程上打开设备并开始（处理器未设置前输出静音）。阻塞到打开完成或超时。
     * 失败时已经释放了全部对象（或交给了卡住的音频线程），抛出的消息里是每侧模式链的原因。
     */
    public void open(Options o) throws WasapiException {
        if (opened) throw new IllegalStateException("already opened");
        opened = true;
        opts = new Options(o.input() == null ? "" : o.input(), o.output() == null ? "" : o.output(),
                Math.max(1, o.blockFrames()), Math.max(0, o.channel()), o.exclusive(),
                o.minecraftDevice() == null ? "" : o.minecraftDevice(), o.strictNames());
        ack.drainPermits();
        loopRun = true;
        startThread(true);
        String err = awaitAck("open");
        if (err != null) {
            boolean hang = ackTimedOut;
            close();
            throw new WasapiException(err, hang);
        }
        LOG.info(describe());
    }

    /** 设置实时处理器（效果链）。 */
    public void start(RealtimeProcessor p) {
        processor = p;
        WasapiDuplex d = duplex;
        if (d != null) d.processor(p);
    }

    /** 暂停并暂存：返回 false 表示流已经出过错（调用者应 close）。处理器被摘掉，恢复后要重新 {@link #start}。 */
    public boolean pause() {
        processor = null;
        WasapiDuplex d = duplex;
        if (d != null) d.processor(null);
        Thread t = thread;
        if (closed || t == null || !t.isAlive() || health != Health.OK) return false;
        ack.drainPermits();
        request = REQ_PAUSE;
        loopRun = false;
        cmd.release();
        return awaitAck("pause") == null;
    }

    /** 恢复暂停的流（有一侧独占时会重新打开设备）。失败抛异常，调用者应 close 再重新打开。 */
    public void resume() throws WasapiException {
        Thread t = thread;
        if (closed || t == null || !t.isAlive()) throw new WasapiException("WASAPI audio thread is not running");
        ack.drainPermits();
        loopRun = true;
        request = REQ_RESUME;
        cmd.release();
        String err = awaitAck("resume");
        if (err != null) throw new WasapiException(err, ackTimedOut);
        LOG.info(describe());
    }

    /** 停止并释放全部（由音频线程自己释放）。join 有上限：超时只记 WARN，不在本线程释放任何对象。 */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        request = REQ_CLOSE;
        loopRun = false;
        cmd.release();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(joinTimeoutMs);
        Thread t = thread;
        while (t != null) {
            long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (left > 0) {
                try { t.join(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
            if (t.isAlive()) break;
            Thread next = thread;   // RPC_E_CHANGED_MODE 时换过线程
            if (next == t) break;
            t = next;
        }
        if (t != null && t.isAlive()) {
            joinTimedOut = true;
            LOG.warn("WASAPI audio thread did not stop within {} ms; leaving its COM objects to it (not releasing them from another thread)", joinTimeoutMs);
        }
    }

    private String awaitAck(String what) {
        ackTimedOut = false;
        try {
            if (!ack.tryAcquire(ackTimeoutMs, TimeUnit.MILLISECONDS)) {
                ackTimedOut = true;
                return "WASAPI " + what + " timed out after " + ackTimeoutMs + " ms";
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "WASAPI " + what + " interrupted";
        }
        return ackError;
    }

    private void startThread(boolean allowComRetry) {
        Thread t = new Thread(() -> threadMain(allowComRetry), allowComRetry ? THREAD_NAME : THREAD_NAME + "-mta");
        t.setDaemon(true);
        t.setPriority(Thread.MAX_PRIORITY);
        thread = t;
        t.start();
    }

    // ================================================================ 音频线程

    private void threadMain(boolean allowComRetry) {
        int hr;
        try {
            hr = api.coInitializeMta();
        } catch (Throwable t) {   // UnsatisfiedLinkError 等
            replyAndExit("CoInitializeEx failed: " + t);
            return;
        }
        if (hr == RPC_E_CHANGED_MODE) {
            if (allowComRetry) {
                // 这个线程已经是单线程套间：换一个新线程
                LOG.warn("WASAPI: thread is already in a single-threaded COM apartment; using a fresh worker thread");
                startThread(false);
            } else {
                replyAndExit("CoInitializeEx: RPC_E_CHANGED_MODE on a fresh thread too; not running WASAPI in a single-threaded apartment");
            }
            return;
        }
        if (hr < 0) {
            replyAndExit("CoInitializeEx: " + name(hr));
            return;
        }
        long mm = 0;
        boolean pendingAck = true;
        String exitError = null;
        try {
            mm = api.mmcssEnter(MMCSS_TASK);
            if (mm == 0) LOG.info("WASAPI: could not join MMCSS '{}'; the audio thread runs at normal priority", MMCSS_TASK);
            String err = openStreams();
            if (err != null) { exitError = err; return; }
            pendingAck = false;
            reply(null);
            for (;;) {
                runLoop();
                stopClients();
                if (request == REQ_CLOSE) return;
                if (health != Health.OK || s.anyExclusive()) teardown();   // 独占：暂停时把声卡让出来
                if (awaitCommand() == REQ_CLOSE) return;
                pendingAck = true;
                err = s != null ? restartKept() : openStreams();
                if (err != null) { exitError = err; return; }
                health = Health.OK;
                pendingAck = false;
                reply(null);
            }
        } catch (Throwable t) {
            exitError = "WASAPI audio thread failed: " + t;
            lastHr = E_POINTER;
            health = Health.ERROR;
            LOG.error("WASAPI audio thread failed", t);
        } finally {
            try { teardown(); } catch (Throwable t) { LOG.warn("WASAPI teardown failed", t); }
            if (mm != 0) {
                try { api.mmcssLeave(mm); } catch (Throwable t) { LOG.warn("WASAPI MMCSS revert failed", t); }
            }
            try { api.coUninitialize(); } catch (Throwable t) { LOG.warn("CoUninitialize failed", t); }
            if (pendingAck) reply(exitError != null ? exitError : "WASAPI audio thread ended");
            else if (exitError != null && health == Health.OK) health = Health.ERROR;
        }
    }

    private void reply(String error) {
        ackError = error;
        ack.release();
    }

    private void replyAndExit(String error) {
        health = Health.ERROR;
        reply(error);
    }

    /** 等命令（在循环外，阻塞无所谓）；暂停命令在这里应答。返回 RESUME 或 CLOSE。 */
    private int awaitCommand() {
        for (;;) {
            cmd.acquireUninterruptibly();
            int r = request;
            if (r == REQ_CLOSE || r == REQ_RESUME) return r;
            if (r == REQ_PAUSE) reply(health == Health.OK ? null : "stream failed: " + health);
        }
    }

    /**
     * 热循环：零分配、不加锁、不打日志。同时等采集、渲染两个事件，各自在自己的事件上处理
     * （独占采集缓冲只有一个周期，不能等到渲染唤醒才读）。超时先探测一次：DEVICE_INVALIDATED / RESOURCES_INVALIDATED
     * （电池没电的声卡实测返回后者）= 断开，否则卡住。
     */
    private void runLoop() {
        WasapiDuplex d = duplex;
        Stream st = s;
        if (d == null || st == null) return;
        long capEv = st.capEvent, renEv = st.renEvent;
        int renStall = stallWakes(st.renPlan), capStall = stallWakes(st.capPlan);
        int capWakesSinceRender = 0;
        boolean watchDefault = st.renMode == WasapiMode.EXCLUSIVE && st.mcFollowsDefault && st.renDevId != null;
        long nextDefaultCheck = System.nanoTime() + DEFAULT_CHECK_NS;
        while (loopRun) {
            int w = api.waitForTwo(capEv, renEv, EVENT_TIMEOUT_MS);
            if (!loopRun) break;
            int hr;
            if (w == WAIT_OBJECT_0) {
                hr = d.captureWake();
                capWakesSinceRender++;
            } else if (w == WAIT_OBJECT_0 + 1) {
                hr = d.renderWake();
                capWakesSinceRender = 0;
            } else if (w == WAIT_TIMEOUT) {
                timeoutOrGone(d, w);
                break;
            } else {
                lastHr = w;
                health = Health.ERROR;
                break;
            }
            if (hr < 0) {
                lastHr = hr;
                health = deviceGone(hr) ? Health.DISCONNECTED : Health.ERROR;   // DEVICE_ / RESOURCES_INVALIDATED
                break;
            }
            if (d.renderWakesWithoutCapture() > renStall || capWakesSinceRender > capStall) {
                timeoutOrGone(d, WAIT_TIMEOUT);
                break;
            }
            if (watchDefault) {   // 每秒一次（会分配一点：COM 设备 id 字符串），不在每个周期的路径上
                long now = System.nanoTime();
                if (now - nextDefaultCheck >= 0) {
                    nextDefaultCheck = now + DEFAULT_CHECK_NS;
                    if (defaultIsRenderDevice(st)) {
                        defaultConflict = true;   // 引擎看到后走重开（渲染改成共享）；流本身照常跑到那时
                        watchDefault = false;
                    }
                }
            }
        }
    }

    /** eMultimedia 默认渲染设备是不是现在独占着的渲染设备（Minecraft / OpenAL Soft 跟着它走）。出错按"不是"。 */
    private boolean defaultIsRenderDevice(Stream st) {
        try {
            WasapiApi.Enumerator en = st.en;
            if (en == null) return false;
            ComResult<WasapiApi.Device> dr = en.defaultDevice(E_RENDER, E_MULTIMEDIA);
            if (!dr.ok()) return false;
            try {
                return st.renDevId.equals(dr.value().id());
            } finally {
                dr.value().release();
            }
        } catch (Throwable t) {
            return false;
        }
    }

    /** 事件不来 / 一侧没动静：拔掉的设备常常就是这样。探测一次区分断开和卡住。 */
    private void timeoutOrGone(WasapiDuplex d, int why) {
        int p = d.probe();
        lastHr = p != S_OK ? p : why;
        health = deviceGone(p) ? Health.DISCONNECTED : Health.STALLED;
    }

    private static int stallWakes(PeriodPlan p) {
        double periodMs = p.periodFrames() * 1000.0 / p.rate();
        return (int) Math.max(10, Math.ceil(STALL_MS / Math.max(0.5, periodMs)));
    }

    // ---------------------------------------------------------------- 打开

    /**
     * 枚举 → 按名字匹配 → 探测两侧（混音格式、设备周期）→ 渲染走自己的模式链 → 采集按渲染的采样率走自己的模式链
     * → 事件 / 服务 / 预填 / Start（失败就把出错那一侧降一级再来）。返回 null 表示成功，否则是原因。
     */
    private String openStreams() {
        Options o = opts;
        Stream st = new Stream();
        s = st;
        st.capChain = new ModeChain(o.exclusive(), false);
        st.renChain = new ModeChain(o.exclusive(), false);
        WasapiMode first = firstMode;
        for (WasapiMode m : MODES) {
            if (m.ordinal() >= first.ordinal()) break;
            st.capChain.fail(m, "skipped (probe starts at " + first.label() + ")");
            st.renChain.fail(m, "skipped (probe starts at " + first.label() + ")");
        }
        ComResult<WasapiApi.Enumerator> er = api.createEnumerator();
        if (!er.ok()) return "device enumerator: " + name(er.hr());
        WasapiApi.Enumerator en = er.value();
        st.en = en;   // 失败返回时由 teardown 释放
        String err = resolve(en, st, o, true);
        if (err != null) return err;
        err = resolve(en, st, o, false);
        if (err != null) return err;
        err = probeSide(st, true);
        if (err != null) return "capture: " + err;
        err = probeSide(st, false);
        if (err != null) return "render: " + err;

        List<WasapiMode> renModes = modes(st.renChain), capModes = modes(st.capChain);
        int ri = 0, ci = 0;
        while (true) {
            if (ri >= renModes.size()) return "no WASAPI mode could be opened: " + summary(st.capChain, st.renChain);
            WasapiMode rm = renModes.get(ri);
            err = openSide(st, false, rm, o);
            if (err != null) {
                st.renChain.fail(rm, err);
                releaseClient(st, false);
                ri++;
                continue;
            }
            WasapiMode cm = null;
            while (ci < capModes.size()) {
                cm = capModes.get(ci);
                err = openSide(st, true, cm, o);
                if (err == null) break;
                st.capChain.fail(cm, err);
                releaseClient(st, true);
                ci++;
                cm = null;
            }
            if (cm == null) return "no WASAPI mode could be opened: " + summary(st.capChain, st.renChain);
            err = finishStreams(st);
            if (err == null) {
                st.renChain.succeeded(rm);
                st.capChain.succeeded(cm);
                st.renMode = rm;
                st.capMode = cm;
                publish(st);
                return null;
            }
            releaseStreamObjects(st);
            boolean cap = err.startsWith("capture:"), ren = err.startsWith("render:");
            if (cap || !ren) { st.capChain.fail(cm, err); ci++; }
            if (ren || !cap) { st.renChain.fail(rm, err); ri++; }
        }
    }

    private static List<WasapiMode> modes(ModeChain c) {
        List<WasapiMode> l = new ArrayList<>(3);
        for (WasapiMode m : MODES) if (c.reason(m) == null) l.add(m);
        return l;
    }

    private static String summary(ModeChain cap, ModeChain ren) {
        return "capture " + cap.summary() + "; render " + ren.summary();
    }

    private String resolve(WasapiApi.Enumerator en, Stream st, Options o, boolean capture) {
        String side = capture ? "capture" : "render";
        int flow = capture ? E_CAPTURE : E_RENDER;
        String want = capture ? o.input() : o.output();
        ComResult<List<MMDeviceEnumerator.DeviceInfo>> lr = en.enumerate(flow);
        if (!lr.ok()) return side + " endpoints: " + name(lr.hr());
        List<MMDeviceEnumerator.DeviceInfo> list = lr.value();
        List<String> names = new ArrayList<>(list.size());
        for (MMDeviceEnumerator.DeviceInfo d : list) names.add(d.name());
        String hit = DeviceNames.resolve(want, names);
        if (hit == null && o.strictNames())
            return side + " device '" + want + "' not found";   // 断开后重开：设备真的没了，不悄悄换成默认设备
        ComResult<WasapiApi.Device> dr;
        String name;
        if (hit != null && !hit.isEmpty()) {
            dr = en.device(list.get(names.indexOf(hit)).id());
            name = hit;
        } else {
            dr = en.defaultDevice(flow);
            name = null;
        }
        if (!dr.ok()) return side + " device: " + name(dr.hr());
        WasapiApi.Device dev = dr.value();
        if (name == null) name = nameOf(list, dev.id());
        if (capture) { st.capDev = dev; st.inName = name; } else {
            st.renDev = dev;
            st.outName = name;
            st.renDevId = dev.id();
            String mc = o.minecraftDevice();
            st.mcFollowsDefault = mc.isEmpty() || DeviceNames.resolve(mc, names) == null;
        }
        // 设定的设备没找到：改用系统默认，并告诉玩家实际用的是哪个（与 CoreAudio 相同的提示格式）
        if (hit == null && st.warning.isEmpty())
            st.warning = "gui.riffcraft." + (capture ? "input" : "output") + "_fallback|" + want + "|" + name;
        if (!capture && o.exclusive()) {
            String why = renderExclusiveBlocked(en, o, want, hit, dev, name, names);
            if (why != null) st.renChain.fail(WasapiMode.EXCLUSIVE, why);
        }
        // 看门狗以前在这个设备的这一侧独占时一直爆音：直接从共享低延迟开始（"重试 WASAPI"清掉）
        ModeChain chain = capture ? st.capChain : st.renChain;
        if (o.exclusive() && chain.reason(WasapiMode.EXCLUSIVE) == null && lockoutKeys.contains(ExclusiveLockouts.key(capture, name)))
            chain.fail(WasapiMode.EXCLUSIVE, UNSTABLE_REASON);
        return null;
    }

    /** 渲染能不能独占：只有明确选了输出设备、而且不是 Minecraft 正在用的那个。返回不能的原因或 null。 */
    private static String renderExclusiveBlocked(WasapiApi.Enumerator en, Options o, String want, String hit,
                                                 WasapiApi.Device dev, String name, List<String> names) {
        if (want.isEmpty() || hit == null || hit.isEmpty())
            return "output is the system default device (Minecraft may be using it)";
        String mc = o.minecraftDevice();
        // Minecraft 的设备名为空、或在 WASAPI 渲染设备里找不到（它会退回系统默认）：都按"跟随系统默认"算
        String mcHit = mc.isEmpty() ? null : DeviceNames.resolve(mc, names);
        boolean same;
        if (mcHit == null) {
            // OpenAL Soft（Minecraft）跟随 eMultimedia 的默认设备，不是 eConsole
            ComResult<WasapiApi.Device> def = en.defaultDevice(E_RENDER, E_MULTIMEDIA);
            if (!def.ok()) return null;
            try {
                String id = def.value().id();
                same = id != null && id.equals(dev.id());
            } finally {
                def.value().release();
            }
        } else {
            same = mcHit.equals(name);
        }
        return same ? "output is the device Minecraft plays through" : null;
    }

    private static String nameOf(List<MMDeviceEnumerator.DeviceInfo> list, String id) {
        for (MMDeviceEnumerator.DeviceInfo d : list) if (d.id().equals(id)) return d.name();
        return "";
    }

    /** 激活一个客户端读混音格式与设备周期；这个客户端留着给第一次尝试用。 */
    private String probeSide(Stream st, boolean capture) {
        WasapiApi.Device dev = capture ? st.capDev : st.renDev;
        ComResult<WasapiApi.Client> cr = dev.activate();
        if (!cr.ok()) return "activate: " + name(cr.hr());
        WasapiApi.Client c = cr.value();
        setClient(st, capture, c);
        ComResult<MixFormat> mr = c.mixFormat();
        if (!mr.ok()) return "GetMixFormat: " + name(mr.hr());
        ComResult<AudioClient.DevicePeriod> pr = c.devicePeriod();
        if (!pr.ok()) return "GetDevicePeriod: " + name(pr.hr());
        if (capture) { st.capMix = mr.value(); st.capDevPeriod = pr.value(); }
        else { st.renMix = mr.value(); st.renDevPeriod = pr.value(); }
        return null;
    }

    /** 这一侧可用的客户端：探测留下的（还没初始化过），否则新激活一个。 */
    private static ComResult<WasapiApi.Client> client(Stream st, boolean capture) {
        WasapiApi.Client c = capture ? st.capClient : st.renClient;
        if (c != null) return ComResult.of(S_OK, c);
        ComResult<WasapiApi.Client> cr = (capture ? st.capDev : st.renDev).activate();
        if (cr.ok()) setClient(st, capture, cr.value());
        return cr;
    }

    private String openSide(Stream st, boolean capture, WasapiMode m, Options o) {
        ComResult<WasapiApi.Client> cr = client(st, capture);
        if (!cr.ok()) return "activate: " + name(cr.hr());
        WasapiApi.Client c = cr.value();
        MixFormat mix = capture ? st.capMix : st.renMix;
        return switch (m) {
            case EXCLUSIVE -> openExclusive(st, capture, c, mix, o);
            case SHARED_LOW -> openSharedLow(st, capture, c, mix, o);
            case SHARED -> openShared(st, capture, c, mix);
            default -> "not a WASAPI mode";
        };
    }

    private String openExclusive(Stream st, boolean capture, WasapiApi.Client first, MixFormat mix, Options o) {
        // 渲染先开：48 k / 44.1 k / 混音采样率里挑设备支持的；采集只能用渲染定下的采样率
        int[] rates = capture ? new int[]{st.renFmt.rate()} : new int[]{48000, 44100, mix.rate()};
        int[] realHr = {0};
        Predicate<WasapiFormat.Format> renderOk = f -> {
            int hr = first.isFormatSupportedExclusive(WaveFormatExtensible.encode(f));
            if (hr < 0 && hr != AUDCLNT_E_UNSUPPORTED_FORMAT) realHr[0] = hr;   // 设备被占用 / 不允许独占：保留真正原因
            return hr == S_OK;
        };
        Optional<WasapiFormat.Format> fo = Optional.empty();
        if (!capture && st.capChain.reason(WasapiMode.EXCLUSIVE) == null) {
            // M3 联合协商：采集也可能独占时，渲染只挑两侧都能独占的采样率（候选再加上采集的混音采样率）；
            // 没有共同采样率才按渲染自己挑（采集随后在共享模式里转换）
            ComResult<WasapiApi.Client> cc = client(st, true);
            if (cc.ok()) {
                WasapiApi.Client capC = cc.value();
                int capCh = st.capMix.channels();
                Map<Integer, Boolean> capRate = new HashMap<>();
                int[] joint = {48000, 44100, mix.rate(), st.capMix.rate()};
                fo = WasapiFormat.negotiate(joint, mix.channels(), f -> renderOk.test(f)
                        && capRate.computeIfAbsent(f.rate(), r -> WasapiFormat.negotiate(new int[]{r}, capCh,
                                g -> capC.isFormatSupportedExclusive(WaveFormatExtensible.encode(g)) == S_OK).isPresent()));
            }
        }
        if (fo.isEmpty()) fo = WasapiFormat.negotiate(rates, mix.channels(), renderOk);
        if (fo.isEmpty()) {
            if (realHr[0] != 0) return "IsFormatSupported: " + name(realHr[0]);
            if (!capture) return "no supported exclusive format";
            String rm = st.renPlan == null ? "?" : st.renPlan.mode().label();
            return "no supported exclusive format at " + st.renFmt.rate() + " Hz (render runs " + rm + " at "
                    + st.renFmt.rate() + " Hz and capture must match it"
                    + (st.renPlan != null && st.renPlan.mode() == WasapiMode.EXCLUSIVE
                        ? "; no rate is accepted exclusively by both devices)"
                        : "; capture mix is " + st.capMix.rate() + " Hz" + (st.capMix.rate() != st.renFmt.rate() ? ", sample rates differ)" : ")"));
        }
        WasapiFormat.Format fmt = fo.get();
        AudioClient.DevicePeriod dp = capture ? st.capDevPeriod : st.renDevPeriod;
        // 共同周期：两侧都独占时先试 max(采集最小, 渲染最小, 块)
        int floor = o.blockFrames();
        if (!capture && st.capChain.reason(WasapiMode.EXCLUSIVE) == null)
            floor = Math.max(floor, PeriodPlan.hnsToFrames(st.capDevPeriod.minHns(), fmt.rate()));
        if (capture && st.renMode == null && st.renPlan != null && st.renPlan.mode() == WasapiMode.EXCLUSIVE)
            floor = Math.max(floor, st.renPlan.periodFrames());
        if (!capture) floor = Math.max(floor, PeriodPlan.hnsToFrames(renderFloorsMs.getOrDefault(st.outName == null ? "" : st.outName, 0) * 10_000L, fmt.rate()));
        PeriodPlan plan = PeriodPlan.exclusive(dp.minHns(), fmt.rate(), floor);
        byte[] wf = WaveFormatExtensible.encode(fmt);
        WasapiApi.Client c = first;
        int hr = c.initialize(AUDCLNT_SHAREMODE_EXCLUSIVE, AUDCLNT_STREAMFLAGS_EVENTCALLBACK, plan.periodHns(), plan.periodHns(), wf);
        if (hr == AUDCLNT_E_BUFFER_SIZE_NOT_ALIGNED) {
            // 微软文档流程：取对齐后的帧数 → 释放 → 重新激活 → 用对齐的时长再初始化
            ComResult<Integer> bs = c.bufferSize();
            if (!bs.ok()) return "GetBufferSize after BUFFER_SIZE_NOT_ALIGNED: " + name(bs.hr());
            releaseClient(st, capture);
            ComResult<WasapiApi.Client> cr = client(st, capture);
            if (!cr.ok()) return "re-activate after BUFFER_SIZE_NOT_ALIGNED: " + name(cr.hr());
            c = cr.value();
            plan = PeriodPlan.exclusiveRetry(bs.value(), fmt.rate());
            hr = c.initialize(AUDCLNT_SHAREMODE_EXCLUSIVE, AUDCLNT_STREAMFLAGS_EVENTCALLBACK, plan.periodHns(), plan.periodHns(), wf);
        }
        if (hr < 0) return "Initialize(exclusive " + fmt.kind() + " " + fmt.rate() + " Hz, " + plan.periodFrames() + " frames): " + name(hr);
        return setSide(st, capture, c, fmt, plan);
    }

    private String openSharedLow(Stream st, boolean capture, WasapiApi.Client c, MixFormat mix, Options o) {
        if (!c.hasClient3()) return "IAudioClient3 unavailable (Windows 10 1607+ needed)";
        Optional<WasapiFormat.Format> fo = mix.toFormat();
        if (fo.isEmpty()) return "unsupported mix format " + mix;
        if (capture && mix.rate() != st.renFmt.rate())
            return "mix rates differ (capture " + mix.rate() + " Hz, render " + st.renFmt.rate() + " Hz)";
        ComResult<AudioClient.EnginePeriod> ep = c.sharedModeEnginePeriod(mix.raw());
        if (!ep.ok()) return "GetSharedModeEnginePeriod: " + name(ep.hr());
        AudioClient.EnginePeriod e = ep.value();
        PeriodPlan plan = PeriodPlan.sharedLow(e.fundamentalFrames(), e.minFrames(), e.maxFrames(), o.blockFrames(), mix.rate());
        int hr = c.initializeSharedAudioStream(AUDCLNT_STREAMFLAGS_EVENTCALLBACK, plan.periodFrames(), mix.raw());
        if (hr == AUDCLNT_E_ENGINE_PERIODICITY_LOCKED) {
            // 端点的引擎周期已经被别的流（比如远程混音输出）定了：用它的周期重试一次，而不是直接降到普通共享
            ComResult<Integer> cur = c.currentSharedModeEnginePeriod();
            if (cur.ok() && cur.value() > 0 && cur.value() != plan.periodFrames()) {
                LOG.info("WASAPI {}: engine period locked at {} frames by another stream; using it", capture ? "capture" : "render", cur.value());
                releaseClient(st, capture);
                ComResult<WasapiApi.Client> cr = client(st, capture);
                if (!cr.ok()) return "re-activate after ENGINE_PERIODICITY_LOCKED: " + name(cr.hr());
                c = cr.value();
                plan = new PeriodPlan(WasapiMode.SHARED_LOW, mix.rate(), cur.value(), 2 * cur.value(), 0);
                hr = c.initializeSharedAudioStream(AUDCLNT_STREAMFLAGS_EVENTCALLBACK, plan.periodFrames(), mix.raw());
            }
        }
        if (hr < 0) return "InitializeSharedAudioStream(" + plan.periodFrames() + " frames): " + name(hr);
        // 引擎周期可能已经被别的程序定了（更大）：按实际的算
        ComResult<Integer> cur = c.currentSharedModeEnginePeriod();
        if (cur.ok() && cur.value() > 0 && cur.value() != plan.periodFrames()) {
            LOG.info("WASAPI {}: requested a {}-frame engine period, the engine runs at {} frames", capture ? "capture" : "render",
                    plan.periodFrames(), cur.value());
            plan = new PeriodPlan(WasapiMode.SHARED_LOW, mix.rate(), cur.value(), 2 * cur.value(), 0);
        }
        return setSide(st, capture, c, fo.get(), plan);
    }

    private String openShared(Stream st, boolean capture, WasapiApi.Client c, MixFormat mix) {
        Optional<WasapiFormat.Format> fo = mix.toFormat();
        if (fo.isEmpty()) return "unsupported mix format " + mix;
        WasapiFormat.Format fmt = fo.get();
        byte[] wf = mix.raw();
        int flags = AUDCLNT_STREAMFLAGS_EVENTCALLBACK;
        if (capture && mix.rate() != st.renFmt.rate()) {
            // 输入设备混音采样率与输出不同：让 Windows 转换（只有普通共享模式支持）
            fmt = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, st.renFmt.rate(), mix.channels());
            wf = WaveFormatExtensible.encode(fmt);
            flags |= AUTOCONVERT_FLAGS;
        }
        AudioClient.DevicePeriod dp = capture ? st.capDevPeriod : st.renDevPeriod;
        PeriodPlan plan = PeriodPlan.shared(dp.defaultHns(), fmt.rate());
        int hr = c.initialize(AUDCLNT_SHAREMODE_SHARED, flags, 0, 0, wf);
        if (hr < 0) return "Initialize(shared): " + name(hr);
        return setSide(st, capture, c, fmt, plan);
    }

    private static String setSide(Stream st, boolean capture, WasapiApi.Client c, WasapiFormat.Format fmt, PeriodPlan plan) {
        ComResult<Integer> bs = c.bufferSize();
        if (!bs.ok()) return "GetBufferSize: " + name(bs.hr());
        int frames = Math.max(1, bs.value());
        if (capture) { st.capFmt = fmt; st.capPlan = plan; st.capBuffer = frames; }
        else { st.renFmt = fmt; st.renPlan = plan; st.renBuffer = frames; }
        return null;
    }

    private static void setClient(Stream st, boolean capture, WasapiApi.Client c) {
        if (capture) st.capClient = c; else st.renClient = c;
    }

    private static void releaseClient(Stream st, boolean capture) {
        WasapiApi.Client c = capture ? st.capClient : st.renClient;
        if (c != null) c.release();
        setClient(st, capture, null);
    }

    /** 事件 → SetEventHandle → GetService → 流延迟 → 预填静音 → Start。 */
    private String finishStreams(Stream st) {
        st.capEvent = api.createEvent();
        if (st.capEvent == 0) return createEventFailed();
        st.renEvent = api.createEvent();
        if (st.renEvent == 0) return createEventFailed();
        int hr = st.capClient.setEventHandle(st.capEvent);
        if (hr < 0) return "capture: SetEventHandle: " + name(hr);
        hr = st.renClient.setEventHandle(st.renEvent);
        if (hr < 0) return "render: SetEventHandle: " + name(hr);
        ComResult<WasapiApi.Capture> cc = st.capClient.captureClient(st.capBuffer);
        if (!cc.ok()) return "capture: GetService(IAudioCaptureClient): " + name(cc.hr());
        st.capture = cc.value();
        ComResult<WasapiApi.Render> rc = st.renClient.renderClient(st.renBuffer);
        if (!rc.ok()) return "render: GetService(IAudioRenderClient): " + name(rc.hr());
        st.render = rc.value();
        ComResult<Long> cl = st.capClient.streamLatency(), rl = st.renClient.streamLatency();
        st.capLat = cl.ok() ? cl.value() : 0;
        st.renLat = rl.ok() ? rl.value() : 0;
        return prefillAndStart(st, WasapiDuplex.sharedTarget(st.renPlan.periodFrames(), st.renBuffer, st.renFmt.rate()));
    }

    private String createEventFailed() {
        int err;
        try { err = api.lastOsError(); } catch (Throwable t) { err = 0; }
        return "CreateEvent failed (GetLastError=" + err + ")";
    }

    /** 预填静音：独占 = 整个缓冲（一个周期）；共享 = 只到水位（一个周期 + 余量，见 {@link WasapiDuplex#sharedTarget}）。 */
    private static String prefillAndStart(Stream st, int sharedTarget) {
        int fill = st.renPlan.mode() == WasapiMode.EXCLUSIVE ? st.renBuffer : Math.min(st.renBuffer, sharedTarget);
        int hr = st.render.getBuffer(fill);
        if (hr < 0) return "render: prefill GetBuffer: " + name(hr);
        hr = st.render.releaseBuffer(fill, AUDCLNT_BUFFERFLAGS_SILENT);
        if (hr < 0) return "render: prefill ReleaseBuffer: " + name(hr);
        hr = st.capClient.start();
        if (hr < 0) return "capture: Start: " + name(hr);
        st.capStarted = true;
        hr = st.renClient.start();
        if (hr < 0) return "render: Start: " + name(hr);
        st.renStarted = true;
        return null;
    }

    /** 都是共享模式时从暂停恢复：Reset 清掉旧数据 → 预填 → Start。 */
    private String restartKept() {
        Stream st = s;
        int hr = st.capClient.reset();
        if (hr < 0) return "capture: Reset: " + name(hr);
        hr = st.renClient.reset();
        if (hr < 0) return "render: Reset: " + name(hr);
        WasapiDuplex d = duplex;
        if (d != null) d.clearBacklog();
        return prefillAndStart(st, d != null ? d.renderTarget()
                : WasapiDuplex.sharedTarget(st.renPlan.periodFrames(), st.renBuffer, st.renFmt.rate()));
    }

    private void publish(Stream st) {
        WasapiDuplex d = new WasapiDuplex(st.capture, st.render, st.renClient, st.capFmt, st.renFmt, opts.channel(),
                st.renMode == WasapiMode.EXCLUSIVE, st.capPlan.periodFrames(), st.capBuffer, st.renPlan.periodFrames(), st.renBuffer);
        info = new Info(st.capMode, st.renMode, st.capChain, st.renChain, st.capFmt, st.renFmt, st.capPlan, st.renPlan,
                st.capBuffer, st.renBuffer, st.capLat, st.renLat, st.inName, st.outName, st.warning);
        // 独占采集开头约 0.7 s 的瞬态：处理器输入先静音保持，再淡入（共享不保持）
        d.captureHold(st.capMode == WasapiMode.EXCLUSIVE ? (int) Math.round(st.capFmt.rate() * exclusiveHoldS) : 0);
        duplex = d;
        d.processor(processor);
        health = Health.OK;
        defaultConflict = false;
        String bindFail = api.hotBindingFailure();
        LOG.info("WASAPI hot path: client direct={} capture direct={} render direct={}{}", st.renClient.isDirect(),
                st.capture.isDirect(), st.render.isDirect(), bindFail == null ? "" : " (binding failure: " + bindFail + ")");
    }

    // ---------------------------------------------------------------- 释放（只在音频线程）

    private void stopClients() {
        Stream st = s;
        if (st == null) return;
        if (st.capStarted) { st.capClient.stop(); st.capStarted = false; }
        if (st.renStarted) { st.renClient.stop(); st.renStarted = false; }
    }

    /** Stop → Release 服务 → Release 客户端 → CloseHandle。设备留着（下一级模式还要用）。 */
    private void releaseStreamObjects(Stream st) {
        if (st.capStarted && st.capClient != null) st.capClient.stop();
        if (st.renStarted && st.renClient != null) st.renClient.stop();
        st.capStarted = st.renStarted = false;
        if (st.capture != null) { st.capture.release(); st.capture = null; }
        if (st.render != null) { st.render.release(); st.render = null; }
        releaseClient(st, true);
        releaseClient(st, false);
        if (st.capEvent != 0) { api.closeHandle(st.capEvent); st.capEvent = 0; }
        if (st.renEvent != 0) { api.closeHandle(st.renEvent); st.renEvent = 0; }
    }

    private void teardown() {
        Stream st = s;
        if (st == null) return;
        duplex = null;
        s = null;
        releaseStreamObjects(st);
        if (st.capDev != null) { st.capDev.release(); st.capDev = null; }
        if (st.renDev != null) { st.renDev.release(); st.renDev = null; }
        if (st.en != null) { st.en.release(); st.en = null; }
    }

    // ================================================================ 状态（任何线程）

    public Health health() { return health; }

    /**
     * 渲染独占在某设备上、Minecraft 跟随系统默认设备，而 Windows 的默认播放设备（eMultimedia）现在变成了这个设备：
     * 违反"独占只用在不是 Minecraft 的设备上"。引擎看到后重开（重开时 {@code renderExclusiveBlocked} 会挡住独占）。
     */
    public boolean renderDefaultConflict() { return defaultConflict; }

    public String lastError() { return name(lastHr); }

    public boolean joinTimedOut() { return joinTimedOut; }

    public WasapiMode captureMode() { Info i = info; return i == null ? null : i.capMode(); }

    public WasapiMode renderMode() { Info i = info; return i == null ? null : i.renMode(); }

    public ModeChain captureChain() { Info i = info; return i == null ? null : i.capChain(); }

    public ModeChain renderChain() { Info i = info; return i == null ? null : i.renChain(); }

    /** 例如 "capture using exclusive; render using shared-low (exclusive: output is the system default device ...)"。 */
    public String modeSummary() { Info i = info; return i == null ? "" : summary(i.capChain(), i.renChain()); }

    public double sampleRate() { Info i = info; return i == null ? 48000 : i.renFmt().rate(); }

    /** 渲染周期（帧）。 */
    public int periodFrames() { Info i = info; return i == null ? 0 : i.renPlan().periodFrames(); }

    public int capturePeriodFrames() { Info i = info; return i == null ? 0 : i.capPlan().periodFrames(); }

    public WasapiFormat.Format captureFormat() { Info i = info; return i == null ? null : i.capFmt(); }

    public WasapiFormat.Format renderFormat() { Info i = info; return i == null ? null : i.renFmt(); }

    public String inputName() { Info i = info; return i == null ? "" : i.inName(); }

    public String outputName() { Info i = info; return i == null ? "" : i.outName(); }

    public String warning() { Info i = info; return i == null ? "" : i.warning(); }

    public int captureBufferFrames() { Info i = info; return i == null ? 0 : i.capBuffer(); }

    public int renderBufferFrames() { Info i = info; return i == null ? 0 : i.renBuffer(); }

    /** 仅 {@link WasapiProbe}：打开前设置模式链的起点。 */
    void probeFirstMode(WasapiMode m) { firstMode = m == null || m == WasapiMode.OPENAL ? WasapiMode.EXCLUSIVE : m; }

    // ---------------------------------------------------------------- 独占看门狗（监视线程）

    /**
     * 看门狗触发一次的结果：要锁定哪一侧（先怪采集：驱动合并事件 / DATA_DISCONTINUITY / 环形缓冲空都是采集侧的典型症状；
     * 采集已经不是独占时才怪渲染——第二次触发就会锁到渲染）、设备名、窗口里的计数。
     * <p>已知并接受（终审 M3）：两侧都独占、其实是渲染不稳时，第一次触发仍先锁采集；采集改共享后第二次触发才锁渲染，
     * 但采集那条锁定不会撤销，要等玩家按"重试 WASAPI"才清掉——代价是采集多出几毫秒（共享低延迟），换来不在启动时同时惩罚两侧。
     */
    public record WatchdogTrip(boolean capture, String device, long glitches, long underruns, long periods, double windowSeconds) {}

    /** 打开前设置："独占不稳定"锁定的键（{@link ExclusiveLockouts#key}）快照；这些设备的那一侧跳过独占。 */
    public void exclusiveLockouts(java.util.Set<String> keys) { lockoutKeys = keys == null ? java.util.Set.of() : java.util.Set.copyOf(keys); }

    /**
     * 独占渲染跑起来以后声卡取得太慢：只播出了 ratio（0~1）的声音。引擎据此换更长的独占周期，还不行才改共享。
     */
    public record SlowRender(String device, double periodMs, double ratio) {}

    /** 打开前设置：各输出设备的独占渲染周期下限（ms）。 */
    public void exclusiveRenderFloors(Map<String, Integer> ms) { renderFloorsMs = ms == null ? Map.of() : Map.copyOf(ms); }

    /** {@link #pollWatchdog} 返回 true 之后：是因为声卡取得太慢则非 null，否则看 {@link #watchdogTrip()}。 */
    public SlowRender slowRender() { return slowRender; }

    /** 仅测试：改独占采集的静音保持（秒）。 */
    void exclusiveCaptureHoldSeconds(double s) { exclusiveHoldS = Math.max(0, s); }

    /**
     * 监视线程（引擎 100 ms 循环 / 探针）调用：有一侧独占时把循环体已有的计数器喂给 {@link ExclusiveWatchdog}。
     * 渲染周期数按时间算（周期时长 × 经过时间），不在音频线程上加计数。触发返回 true（每条流一次），之后 {@link #watchdogTrip()}。
     * 只在一个线程上调用。
     */
    public boolean pollWatchdog(long nowNs) {
        Info i = info;
        WasapiDuplex d = duplex;
        if (i == null || d == null || health != Health.OK) return false;
        if (i.capMode() != WasapiMode.EXCLUSIVE && i.renMode() != WasapiMode.EXCLUSIVE) return false;
        if (d != wdFor) {   // 新的一条流（打开 / 独占恢复都会新建循环体）：重新计宽限期
            wdFor = d;
            wd = new ExclusiveWatchdog(nowNs);
            wdStart = nowNs;
            rateCheck = renderRateCheckForTest && i.renMode() == WasapiMode.EXCLUSIVE ? new RenderRateCheck(nowNs, i.renFmt().rate()) : null;
            slowRender = null;
        }
        if (rateCheck != null && rateCheck.sample(nowNs, d.renderedFrames())) {
            slowRender = new SlowRender(i.outName() == null ? "" : i.outName(), i.renPlan().periodFrames() * 1000.0 / i.renFmt().rate(), rateCheck.ratio());
            return true;
        }
        long periods = (long) ((nowNs - wdStart) / 1e9 * i.renFmt().rate() / Math.max(1, i.renPlan().periodFrames()));
        if (!wd.sample(nowNs, d.glitches(), d.underruns(), periods)) return false;
        boolean cap = i.capMode() == WasapiMode.EXCLUSIVE;
        trip = new WatchdogTrip(cap, cap ? i.inName() : i.outName(), wd.windowGlitches(), wd.windowUnderruns(),
                wd.windowPeriods(), wd.windowSeconds());
        return true;
    }

    /** 最近一次触发（没有为 null）。 */
    public WatchdogTrip watchdogTrip() { return trip; }

    public boolean watchdogTripped() { return trip != null || slowRender != null; }

    /** 采集 / 渲染流延迟（毫秒，GetStreamLatency）。 */
    public double captureStreamLatencyMs() { Info i = info; return i == null ? 0 : i.capLatHns() / 10_000.0; }

    public double renderStreamLatencyMs() { Info i = info; return i == null ? 0 : i.renLatHns() / 10_000.0; }

    /** 仅 {@link WasapiProbe}：当前循环体（关闭后为 null），读计数用。 */
    WasapiDuplex probeDuplex() { return duplex; }

    /**
     * 输入 = 采集周期 + 采集流延迟；处理块 = 渲染周期；排队 = 环形缓冲平滑积压（{@link WasapiDuplex#backlogAvg}）+ 等下一次渲染唤醒（最多一个渲染周期）；
     * 设备 = 渲染端排队（独占：缓冲 = 一个周期；共享：水位 = 一个周期 + 余量）+ 渲染流延迟。估算值。
     */
    public LatencyEstimate latency() { return estimate(info, duplex); }

    static LatencyEstimate estimate(Info i, WasapiDuplex d) {
        if (i == null) return LatencyEstimate.UNKNOWN;
        double rate = i.renFmt().rate();
        double renPeriodMs = i.renPlan().periodFrames() * 1000.0 / rate;
        double in = i.capPlan().periodFrames() * 1000.0 / rate + i.capLatHns() / 10_000.0;
        // 积压用平滑值：采集事件被合并时瞬时积压按整包跳，快照会让估算差出整个周期
        double queue = (d == null ? 0 : d.backlogAvg() * 1000.0 / rate) + renPeriodMs;
        int renQueued = i.renMode() == WasapiMode.EXCLUSIVE ? i.renBuffer()
                : d != null ? d.renderTarget() : WasapiDuplex.sharedTarget(i.renPlan().periodFrames(), i.renBuffer(), (int) rate);
        double dev = renQueued * 1000.0 / rate + i.renLatHns() / 10_000.0;
        return new LatencyEstimate(in, renPeriodMs, queue, dev);
    }

    /** 启动时的一行：每侧模式、格式、采样率、周期、缓冲、估算往返延迟、设备名、回退原因。 */
    public String describe() {
        Info i = info;
        if (i == null) return "WASAPI not open";
        double rate = i.renFmt().rate();
        return String.format(Locale.ROOT,
                "WASAPI started: capture=%s render=%s format=%s/%dch -> %s/%dch rate=%d period=%d frames (%.2f ms) in, "
                        + "%d frames (%.2f ms) out, buffer=%d/%d frames, est. round trip=%.1f ms, in='%s' out='%s' [%s]",
                i.capMode().label(), i.renMode().label(), i.capFmt().kind(), i.capFmt().channels(), i.renFmt().kind(),
                i.renFmt().channels(), (int) rate, i.capPlan().periodFrames(), i.capPlan().periodFrames() * 1000.0 / rate,
                i.renPlan().periodFrames(), i.renPlan().periodFrames() * 1000.0 / rate, i.capBuffer(), i.renBuffer(),
                latency().totalMs(), i.inName(), i.outName(), summary(i.capChain(), i.renChain()));
    }

    /** 附在每秒/每分钟电平日志后面的计数。 */
    public String stats() {
        Info i = info;
        WasapiDuplex d = duplex;
        if (i == null || d == null) return "mode=" + (i == null ? "none" : i.capMode().label() + "/" + i.renMode().label()) + " (stopped)";
        return String.format(Locale.ROOT, "mode=%s/%s period=%d/%d glitches=%d underruns=%d renderStarved=%d drops=%d drift=+%d/-%d ring=%d outPeak=%.3f",
                i.capMode().label(), i.renMode().label(), i.capPlan().periodFrames(), i.renPlan().periodFrames(),
                d.glitches(), d.underruns(), d.renderStarved(), d.drops(), d.driftDrops(), d.driftDups(), d.backlog(), d.takeOutPeak());
    }

    private static String name(int hr) { return WasapiIds.name(hr); }

    // ================================================================ 设备列表（K 菜单）

    /**
     * 在一个新的工作线程上（CoInitializeEx(MTA)）枚举设备名，不阻塞调用者：调用者可能是渲染线程（GLFW 的 OleInitialize
     * 让它是 STA，而且不能卡）。完成后在工作线程上回调 done 或 failed。
     */
    public static Thread enumerateAsync(WasapiApi api, boolean input, Consumer<List<String>> done, Consumer<Throwable> failed) {
        Thread t = new Thread(() -> {
            boolean init = false;
            List<String> names = null;
            Throwable err = null;
            try {
                int hr = api.coInitializeMta();
                init = hr >= 0;
                if (!init) throw new IllegalStateException("CoInitializeEx: " + name(hr));
                ComResult<WasapiApi.Enumerator> er = api.createEnumerator();
                if (!er.ok()) throw new IllegalStateException("device enumerator: " + name(er.hr()));
                try {
                    ComResult<List<MMDeviceEnumerator.DeviceInfo>> lr = er.value().enumerate(input ? E_CAPTURE : E_RENDER);
                    if (!lr.ok()) throw new IllegalStateException("EnumAudioEndpoints: " + name(lr.hr()));
                    names = new ArrayList<>();
                    for (MMDeviceEnumerator.DeviceInfo d : lr.value()) names.add(d.name());
                } finally {
                    er.value().release();
                }
            } catch (Throwable e) {
                err = e;
            } finally {
                if (init) {
                    try { api.coUninitialize(); } catch (Throwable ignored) { /* 尽力 */ }
                }
            }
            if (err != null) failed.accept(err); else done.accept(names);
        }, THREAD_NAME + "-Enum");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** 同步版本（等最多 3 秒）；测试和非渲染线程用。 */
    public static List<String> listDevices(WasapiApi api, boolean input) throws Exception {
        return listDevices(api, input, 3000);
    }

    public static List<String> listDevices(WasapiApi api, boolean input, long timeoutMs) throws Exception {
        AtomicReference<List<String>> out = new AtomicReference<>();
        AtomicReference<Throwable> err = new AtomicReference<>();
        Thread t = enumerateAsync(api, input, out::set, err::set);
        t.join(timeoutMs);
        if (t.isAlive()) throw new IllegalStateException("WASAPI device enumeration timed out");
        if (err.get() != null) throw new IllegalStateException(err.get().getMessage(), err.get());
        return out.get();
    }
}
