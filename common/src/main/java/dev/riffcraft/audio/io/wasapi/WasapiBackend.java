package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.DeviceNames;
import dev.riffcraft.audio.io.LatencyEstimate;
import dev.riffcraft.audio.io.RealtimeProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;

/**
 * Windows 低延迟后端（WASAPI，事件驱动）。
 *
 * <h2>线程</h2>
 * 一个专用音频线程 {@value #THREAD_NAME} 拥有全部 COM 对象：它 CoInitializeEx(MTA)、加入 MMCSS "Pro Audio"、
 * 打开设备（按 {@link ModeChain} 逐级：独占 → 共享低延迟 → 共享）、跑循环（等渲染事件 → {@link WasapiDuplex#pump}），
 * 结束时自己 Stop → Release → CloseHandle → 退出 MMCSS → CoUninitialize。别的线程（引擎线程）只发命令
 * （open / pause / resume / close）并等应答，从不碰 COM 对象，所以没有跨线程 Release，也就不会 use-after-free。
 * 关闭时 join 有上限：超时就记 WARN 并把对象留给音频线程（它从卡住的调用里回来后自己释放）。
 *
 * <h2>暂停（暂存）</h2>
 * 独占模式占着整块声卡：暂停时 Stop 并释放全部设备对象，别的程序能用；恢复时重新走一遍模式链打开。
 * 共享模式暂停只 Stop（对象留着），恢复时 Reset → 预填静音 → Start。
 *
 * <p>所有原生操作经 {@link WasapiApi}，测试里换成假实现。
 */
public final class WasapiBackend implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    public static final String THREAD_NAME = "RiffCraft-WASAPI";
    static final String MMCSS_TASK = "Pro Audio";
    static final int EVENT_TIMEOUT_MS = 2000;
    /** AUDCLNT_STREAMFLAGS_AUTOCONVERTPCM | AUDCLNT_STREAMFLAGS_SRC_DEFAULT_QUALITY（普通共享模式下输出端采样率与输入不同时用）。 */
    static final int AUTOCONVERT_FLAGS = 0x80000000 | 0x08000000;
    /** 采集端连续多久没有数据算卡住（与事件超时一致）。 */
    static final int CAPTURE_STALL_MS = 2000;

    public enum Health { OK, STALLED, DISCONNECTED, ERROR }

    /** 打开 / 恢复失败（消息里有每一级模式失败的原因）。 */
    public static final class WasapiException extends Exception {
        public WasapiException(String message) { super(message); }
    }

    private final WasapiApi api;
    private final long ackTimeoutMs, joinTimeoutMs;

    // 请求的设置（open 时写，音频线程读）
    private volatile String wantIn = "", wantOut = "";
    private volatile int blockFrames = 128, channel;
    private volatile boolean exclusiveEnabled = true;

    // 线程与命令
    private static final int REQ_RUN = 0, REQ_PAUSE = 1, REQ_RESUME = 2, REQ_CLOSE = 3;
    private volatile Thread thread;
    private final Semaphore cmd = new Semaphore(0), ack = new Semaphore(0);
    private volatile int request = REQ_RUN;
    private volatile boolean loopRun;
    private volatile String ackError;
    private volatile boolean joinTimedOut, opened, closed;

    // 只在音频线程里改
    private Stream s;

    // 给别的线程读的快照
    private volatile Info info;
    private volatile WasapiDuplex duplex;
    private volatile RealtimeProcessor processor;
    private volatile Health health = Health.OK;
    private volatile int lastHr;

    /** 打开成功后的不可变描述。 */
    record Info(WasapiMode mode, ModeChain chain, WasapiFormat.Format capFmt, WasapiFormat.Format renFmt,
                PeriodPlan capPlan, PeriodPlan renPlan, int capBuffer, int renBuffer, long capLatHns, long renLatHns,
                String inName, String outName, String warning) {}

    /** 一套打开中的流（只在音频线程里访问）。 */
    private static final class Stream {
        ModeChain chain;
        WasapiApi.Device capDev, renDev;
        String inName = "", outName = "", warning = "";
        WasapiApi.Client capClient, renClient;
        WasapiApi.Capture capture;
        WasapiApi.Render render;
        long capEvent, renEvent;
        boolean capStarted, renStarted;
        WasapiMode mode;
        WasapiFormat.Format capFmt, renFmt;
        PeriodPlan capPlan, renPlan;
        int capBuffer, renBuffer;
        long capLat, renLat;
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

    /**
     * 在音频线程上打开设备并开始（处理器未设置前输出静音）。阻塞到打开完成或超时。
     * 失败时已经释放了全部对象，抛出的消息里是模式链的原因。
     */
    public void open(String inputDevice, String outputDevice, int blockFrames, int channel, boolean exclusiveEnabled)
            throws WasapiException {
        if (opened) throw new IllegalStateException("already opened");
        opened = true;
        this.wantIn = inputDevice == null ? "" : inputDevice;
        this.wantOut = outputDevice == null ? "" : outputDevice;
        this.blockFrames = Math.max(1, blockFrames);
        this.channel = Math.max(0, channel);
        this.exclusiveEnabled = exclusiveEnabled;
        ack.drainPermits();
        loopRun = true;
        startThread(true);
        String err = awaitAck("open");
        if (err != null) {
            close();
            throw new WasapiException(err);
        }
        LOG.info(describe());
    }

    /** 设置实时处理器（效果链）。 */
    public void start(RealtimeProcessor p) {
        processor = p;
        WasapiDuplex d = duplex;
        if (d != null) d.processor(p);
    }

    /** 暂停并暂存：返回 false 表示流已经出过错（调用者应 close）。 */
    public boolean pause() {
        Thread t = thread;
        if (closed || t == null || !t.isAlive() || health != Health.OK) return false;
        ack.drainPermits();
        request = REQ_PAUSE;
        loopRun = false;
        cmd.release();
        return awaitAck("pause") == null;
    }

    /** 恢复暂停的流（独占模式会重新打开设备）。失败抛异常，调用者应 close 再重新打开。 */
    public void resume() throws WasapiException {
        Thread t = thread;
        if (closed || t == null || !t.isAlive()) throw new WasapiException("WASAPI audio thread is not running");
        ack.drainPermits();
        loopRun = true;
        request = REQ_RESUME;
        cmd.release();
        String err = awaitAck("resume");
        if (err != null) throw new WasapiException(err);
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
        try {
            if (!ack.tryAcquire(ackTimeoutMs, TimeUnit.MILLISECONDS)) return "WASAPI " + what + " timed out after " + ackTimeoutMs + " ms";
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
        if (hr == RPC_E_CHANGED_MODE && allowComRetry) {
            // 这个线程已经是单线程套间：换一个新线程（新线程一定能进 MTA）
            LOG.warn("WASAPI: thread is already in a single-threaded COM apartment; using a fresh worker thread");
            startThread(false);
            return;
        }
        boolean comInit = hr >= 0;
        if (!comInit && hr != RPC_E_CHANGED_MODE) {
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
                if (health != Health.OK || s.mode == WasapiMode.EXCLUSIVE) teardown();   // 独占：暂停时把声卡让出来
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
            if (comInit) {
                try { api.coUninitialize(); } catch (Throwable t) { LOG.warn("CoUninitialize failed", t); }
            }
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
     * 热循环：零分配、不加锁、不打日志。等渲染事件 → pump。超时 = 卡住；DEVICE_INVALIDATED = 断开。
     */
    private void runLoop() {
        WasapiDuplex d = duplex;
        Stream st = s;
        if (d == null || st == null) return;
        long ev = st.renEvent;
        double periodMs = st.renPlan.periodFrames() * 1000.0 / st.renPlan.rate();
        int stallWakes = (int) Math.max(10, Math.ceil(CAPTURE_STALL_MS / Math.max(0.5, periodMs)));
        while (loopRun) {
            int w = api.waitForSingleObject(ev, EVENT_TIMEOUT_MS);
            if (!loopRun) break;
            if (w == WAIT_TIMEOUT) { lastHr = w; health = Health.STALLED; break; }
            if (w != WAIT_OBJECT_0) { lastHr = w; health = Health.ERROR; break; }
            int hr = d.pump();
            if (hr < 0) {
                lastHr = hr;
                health = hr == AUDCLNT_E_DEVICE_INVALIDATED ? Health.DISCONNECTED : Health.ERROR;
                break;
            }
            if (d.emptyWakes() > stallWakes) { health = Health.STALLED; break; }
        }
    }

    // ---------------------------------------------------------------- 打开

    /** 枚举 → 按名字匹配 → 按模式链逐级初始化 → 事件 / 服务 / 预填 / Start。返回 null 表示成功，否则是原因。 */
    private String openStreams() {
        Stream st = new Stream();
        s = st;
        st.chain = new ModeChain(exclusiveEnabled, false);
        ComResult<WasapiApi.Enumerator> er = api.createEnumerator();
        if (!er.ok()) return "device enumerator: " + name(er.hr());
        WasapiApi.Enumerator en = er.value();
        try {
            String err = resolve(en, st, true);
            if (err != null) return err;
            err = resolve(en, st, false);
            if (err != null) return err;
        } finally {
            en.release();
        }
        for (WasapiMode m = st.chain.next(); m != WasapiMode.OPENAL; m = st.chain.next()) {
            String why = tryMode(st, m);
            if (why == null) {
                st.chain.succeeded(m);
                st.mode = m;
                publish(st);
                return null;
            }
            st.chain.fail(m, why);
            releaseStreamObjects(st);
        }
        return "no WASAPI mode could be opened: " + st.chain.summary();
    }

    private String resolve(WasapiApi.Enumerator en, Stream st, boolean capture) {
        String side = capture ? "capture" : "render";
        int flow = capture ? E_CAPTURE : E_RENDER;
        String want = capture ? wantIn : wantOut;
        ComResult<List<MMDeviceEnumerator.DeviceInfo>> lr = en.enumerate(flow);
        if (!lr.ok()) return side + " endpoints: " + name(lr.hr());
        List<MMDeviceEnumerator.DeviceInfo> list = lr.value();
        List<String> names = new ArrayList<>(list.size());
        for (MMDeviceEnumerator.DeviceInfo d : list) names.add(d.name());
        String hit = DeviceNames.resolve(want, names);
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
        if (name == null) {
            String id = dev.id();
            name = "";
            for (MMDeviceEnumerator.DeviceInfo d : list) if (d.id().equals(id)) name = d.name();
        }
        if (capture) { st.capDev = dev; st.inName = name; } else { st.renDev = dev; st.outName = name; }
        // 设定的设备没找到：改用系统默认，并告诉玩家实际用的是哪个（与 CoreAudio 相同的提示格式）
        if (hit == null && st.warning.isEmpty())
            st.warning = "gui.riffcraft." + (capture ? "input" : "output") + "_fallback|" + want + "|" + name;
        return null;
    }

    /** 两侧都按同一模式打开；任何一侧不行就整个模式失败（原因带上是哪一侧）。 */
    private String tryMode(Stream st, WasapiMode m) {
        String e = openSide(st, m, true);
        if (e != null) return "capture: " + e;
        e = openSide(st, m, false);
        if (e != null) return "render: " + e;
        return finishStreams(st);
    }

    private String openSide(Stream st, WasapiMode m, boolean capture) {
        WasapiApi.Device dev = capture ? st.capDev : st.renDev;
        ComResult<WasapiApi.Client> cr = dev.activate();
        if (!cr.ok()) return "activate: " + name(cr.hr());
        setClient(st, capture, cr.value());
        ComResult<MixFormat> mr = cr.value().mixFormat();
        if (!mr.ok()) return "GetMixFormat: " + name(mr.hr());
        MixFormat mix = mr.value();
        return switch (m) {
            case EXCLUSIVE -> openExclusive(st, capture, dev, cr.value(), mix);
            case SHARED_LOW -> openSharedLow(st, capture, cr.value(), mix);
            case SHARED -> openShared(st, capture, cr.value(), mix);
            default -> "not a WASAPI mode";
        };
    }

    private String openExclusive(Stream st, boolean capture, WasapiApi.Device dev, WasapiApi.Client first, MixFormat mix) {
        int[] rates = capture ? new int[]{48000, 44100, mix.rate()} : new int[]{st.capFmt.rate()};
        WasapiApi.Client probe = first;
        Optional<WasapiFormat.Format> fo = WasapiFormat.negotiate(rates, mix.channels(),
                f -> probe.isFormatSupportedExclusive(WaveFormatExtensible.encode(f)) == S_OK);
        if (fo.isEmpty()) return "no supported exclusive format" + (capture ? "" : " at " + st.capFmt.rate() + " Hz");
        WasapiFormat.Format fmt = fo.get();
        ComResult<AudioClient.DevicePeriod> pr = first.devicePeriod();
        if (!pr.ok()) return "GetDevicePeriod: " + name(pr.hr());
        PeriodPlan plan = PeriodPlan.exclusive(pr.value().minHns(), fmt.rate(), blockFrames);
        byte[] wf = WaveFormatExtensible.encode(fmt);
        WasapiApi.Client c = first;
        int hr = c.initialize(AUDCLNT_SHAREMODE_EXCLUSIVE, AUDCLNT_STREAMFLAGS_EVENTCALLBACK, plan.periodHns(), plan.periodHns(), wf);
        if (hr == AUDCLNT_E_BUFFER_SIZE_NOT_ALIGNED) {
            // 微软文档流程：取对齐后的帧数 → 释放 → 重新激活 → 用对齐的时长再初始化
            ComResult<Integer> bs = c.bufferSize();
            if (!bs.ok()) return "GetBufferSize after BUFFER_SIZE_NOT_ALIGNED: " + name(bs.hr());
            c.release();
            setClient(st, capture, null);
            ComResult<WasapiApi.Client> cr = dev.activate();
            if (!cr.ok()) return "re-activate after BUFFER_SIZE_NOT_ALIGNED: " + name(cr.hr());
            c = cr.value();
            setClient(st, capture, c);
            plan = PeriodPlan.exclusiveRetry(bs.value(), fmt.rate());
            hr = c.initialize(AUDCLNT_SHAREMODE_EXCLUSIVE, AUDCLNT_STREAMFLAGS_EVENTCALLBACK, plan.periodHns(), plan.periodHns(), wf);
        }
        if (hr < 0) return "Initialize(exclusive " + fmt.kind() + " " + fmt.rate() + " Hz, " + plan.periodFrames() + " frames): " + name(hr);
        return setSide(st, capture, c, fmt, plan);
    }

    private String openSharedLow(Stream st, boolean capture, WasapiApi.Client c, MixFormat mix) {
        if (!c.hasClient3()) return "IAudioClient3 unavailable (Windows 10 1607+ needed)";
        Optional<WasapiFormat.Format> fo = mix.toFormat();
        if (fo.isEmpty()) return "unsupported mix format " + mix;
        if (!capture && mix.rate() != st.capFmt.rate())
            return "mix rates differ (capture " + st.capFmt.rate() + " Hz, render " + mix.rate() + " Hz)";
        ComResult<AudioClient.EnginePeriod> ep = c.sharedModeEnginePeriod(mix.raw());
        if (!ep.ok()) return "GetSharedModeEnginePeriod: " + name(ep.hr());
        AudioClient.EnginePeriod e = ep.value();
        PeriodPlan plan = PeriodPlan.sharedLow(e.fundamentalFrames(), e.minFrames(), e.maxFrames(), blockFrames, mix.rate());
        int hr = c.initializeSharedAudioStream(AUDCLNT_STREAMFLAGS_EVENTCALLBACK, plan.periodFrames(), mix.raw());
        if (hr < 0) return "InitializeSharedAudioStream(" + plan.periodFrames() + " frames): " + name(hr);
        return setSide(st, capture, c, fo.get(), plan);
    }

    private String openShared(Stream st, boolean capture, WasapiApi.Client c, MixFormat mix) {
        Optional<WasapiFormat.Format> fo = mix.toFormat();
        if (fo.isEmpty()) return "unsupported mix format " + mix;
        WasapiFormat.Format fmt = fo.get();
        byte[] wf = mix.raw();
        int flags = AUDCLNT_STREAMFLAGS_EVENTCALLBACK;
        if (!capture && mix.rate() != st.capFmt.rate()) {
            // 输出设备混音采样率与输入不同：让 Windows 转换（只有普通共享模式支持）
            fmt = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, st.capFmt.rate(), mix.channels());
            wf = WaveFormatExtensible.encode(fmt);
            flags |= AUTOCONVERT_FLAGS;
        }
        ComResult<AudioClient.DevicePeriod> pr = c.devicePeriod();
        if (!pr.ok()) return "GetDevicePeriod: " + name(pr.hr());
        PeriodPlan plan = PeriodPlan.shared(pr.value().defaultHns(), fmt.rate());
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

    /** 事件 → SetEventHandle → GetService → 流延迟 → 预填静音 → Start。 */
    private String finishStreams(Stream st) {
        st.capEvent = api.createEvent();
        if (st.capEvent == 0) return "CreateEvent failed";
        st.renEvent = api.createEvent();
        if (st.renEvent == 0) return "CreateEvent failed";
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
        return prefillAndStart(st);
    }

    private static String prefillAndStart(Stream st) {
        int hr = st.render.getBuffer(st.renBuffer);
        if (hr < 0) return "render: prefill GetBuffer: " + name(hr);
        hr = st.render.releaseBuffer(st.renBuffer, AUDCLNT_BUFFERFLAGS_SILENT);
        if (hr < 0) return "render: prefill ReleaseBuffer: " + name(hr);
        hr = st.capClient.start();
        if (hr < 0) return "capture: Start: " + name(hr);
        st.capStarted = true;
        hr = st.renClient.start();
        if (hr < 0) return "render: Start: " + name(hr);
        st.renStarted = true;
        return null;
    }

    /** 共享模式从暂停恢复：Reset 清掉旧数据 → 预填 → Start。 */
    private String restartKept() {
        Stream st = s;
        int hr = st.capClient.reset();
        if (hr < 0) return "capture: Reset: " + name(hr);
        hr = st.renClient.reset();
        if (hr < 0) return "render: Reset: " + name(hr);
        WasapiDuplex d = duplex;
        if (d != null) d.clearBacklog();
        return prefillAndStart(st);
    }

    private void publish(Stream st) {
        WasapiDuplex d = new WasapiDuplex(st.capture, st.render, st.renClient, st.capFmt, st.renFmt, channel,
                st.mode == WasapiMode.EXCLUSIVE, st.capPlan.periodFrames(), st.capBuffer, st.renPlan.periodFrames(), st.renBuffer);
        info = new Info(st.mode, st.chain, st.capFmt, st.renFmt, st.capPlan, st.renPlan, st.capBuffer, st.renBuffer,
                st.capLat, st.renLat, st.inName, st.outName, st.warning);
        duplex = d;
        d.processor(processor);
        health = Health.OK;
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
        if (st.capClient != null) { st.capClient.release(); st.capClient = null; }
        if (st.renClient != null) { st.renClient.release(); st.renClient = null; }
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
    }

    // ================================================================ 状态（任何线程）

    public Health health() { return health; }

    public String lastError() { return name(lastHr); }

    public boolean joinTimedOut() { return joinTimedOut; }

    public WasapiMode mode() { Info i = info; return i == null ? null : i.mode(); }

    public ModeChain chain() { Info i = info; return i == null ? null : i.chain(); }

    public double sampleRate() { Info i = info; return i == null ? 48000 : i.capFmt().rate(); }

    public int periodFrames() { Info i = info; return i == null ? 0 : i.renPlan().periodFrames(); }

    public WasapiFormat.Format captureFormat() { Info i = info; return i == null ? null : i.capFmt(); }

    public String inputName() { Info i = info; return i == null ? "" : i.inName(); }

    public String outputName() { Info i = info; return i == null ? "" : i.outName(); }

    public String warning() { Info i = info; return i == null ? "" : i.warning(); }

    /** 输入 = 采集周期 + 采集流延迟；处理块 = 渲染周期；排队 = 环形缓冲积压；设备 = 渲染缓冲 + 渲染流延迟。估算值。 */
    public LatencyEstimate latency() {
        Info i = info;
        if (i == null) return LatencyEstimate.UNKNOWN;
        double rate = i.capFmt().rate();
        WasapiDuplex d = duplex;
        double in = i.capPlan().periodFrames() * 1000.0 / rate + i.capLatHns() / 10_000.0;
        double block = i.renPlan().periodFrames() * 1000.0 / rate;
        double queue = d == null ? 0 : d.backlog() * 1000.0 / rate;
        double dev = i.renBuffer() * 1000.0 / rate + i.renLatHns() / 10_000.0;
        return new LatencyEstimate(in, block, queue, dev);
    }

    /** 启动时的一行：模式、格式、采样率、周期、缓冲、估算往返延迟、设备名。 */
    public String describe() {
        Info i = info;
        if (i == null) return "WASAPI not open";
        double rate = i.capFmt().rate();
        return String.format(Locale.ROOT,
                "WASAPI started: mode=%s format=%s/%dch -> %s/%dch rate=%d period=%d frames (%.2f ms) in, %d frames (%.2f ms) out, "
                        + "buffer=%d/%d frames, est. round trip=%.1f ms, in='%s' out='%s' [%s]",
                i.mode().label(), i.capFmt().kind(), i.capFmt().channels(), i.renFmt().kind(), i.renFmt().channels(), (int) rate,
                i.capPlan().periodFrames(), i.capPlan().periodFrames() * 1000.0 / rate,
                i.renPlan().periodFrames(), i.renPlan().periodFrames() * 1000.0 / rate,
                i.capBuffer(), i.renBuffer(), latency().totalMs(), i.inName(), i.outName(), i.chain().summary());
    }

    /** 附在每秒/每分钟电平日志后面的计数。 */
    public String stats() {
        Info i = info;
        WasapiDuplex d = duplex;
        if (i == null || d == null) return "mode=" + (i == null ? "none" : i.mode().label()) + " (stopped)";
        return String.format(Locale.ROOT, "mode=%s period=%d glitches=%d underruns=%d drops=%d drift=+%d/-%d ring=%d outPeak=%.3f",
                i.mode().label(), i.renPlan().periodFrames(), d.glitches(), d.underruns(), d.drops(),
                d.driftDrops(), d.driftDups(), d.backlog(), d.takeOutPeak());
    }

    private static String name(int hr) { return WasapiIds.name(hr); }

    // ================================================================ 设备列表（K 菜单）

    public static List<String> listInputDevices() throws Exception { return listDevices(new NativeWasapiApi(), true); }

    public static List<String> listOutputDevices() throws Exception { return listDevices(new NativeWasapiApi(), false); }

    /**
     * 在一个新的工作线程上（CoInitializeEx(MTA)）枚举设备名：调用者可能是渲染线程，它已经是 STA（GLFW 的 OleInitialize）。
     */
    static List<String> listDevices(WasapiApi api, boolean input) throws Exception {
        AtomicReference<List<String>> out = new AtomicReference<>();
        AtomicReference<Throwable> err = new AtomicReference<>();
        Thread t = new Thread(() -> {
            boolean init = false;
            try {
                int hr = api.coInitializeMta();
                init = hr >= 0;
                if (!init && hr != RPC_E_CHANGED_MODE) throw new IllegalStateException("CoInitializeEx: " + name(hr));
                ComResult<WasapiApi.Enumerator> er = api.createEnumerator();
                if (!er.ok()) throw new IllegalStateException("device enumerator: " + name(er.hr()));
                try {
                    ComResult<List<MMDeviceEnumerator.DeviceInfo>> lr = er.value().enumerate(input ? E_CAPTURE : E_RENDER);
                    if (!lr.ok()) throw new IllegalStateException("EnumAudioEndpoints: " + name(lr.hr()));
                    List<String> names = new ArrayList<>();
                    for (MMDeviceEnumerator.DeviceInfo d : lr.value()) names.add(d.name());
                    out.set(names);
                } finally {
                    er.value().release();
                }
            } catch (Throwable e) {
                err.set(e);
            } finally {
                if (init) api.coUninitialize();
            }
        }, THREAD_NAME + "-Enum");
        t.setDaemon(true);
        t.start();
        t.join(3000);
        if (t.isAlive()) throw new IllegalStateException("WASAPI device enumeration timed out");
        if (err.get() != null) throw new IllegalStateException(err.get().getMessage(), err.get());
        return out.get();
    }
}
