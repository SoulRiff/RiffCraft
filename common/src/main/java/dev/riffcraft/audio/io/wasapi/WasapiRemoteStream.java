package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.DeviceHints;
import dev.riffcraft.audio.io.DeviceNames;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.LongSupplier;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;

/**
 * 远程玩家混音（RemoteMix，48 kHz 交错立体声 float）的 WASAPI <b>共享模式</b>渲染流（Windows）。
 * 绕开 OpenAL Soft 自己的约 50 ms 设备缓冲：事件驱动，每次唤醒只补到 {@link SharedFillTarget} 的水位（一个周期 + 余量，饿了抬高）。
 *
 * <h2>线程</h2>
 * {@link #open} / {@link #pump} / {@link #close} 必须在同一个线程上调（远程混音输出线程）：open 里 CoInitializeEx(MTA)
 * 并加入 MMCSS "Pro Audio"，close 里退出并 CoUninitialize。{@link #renderWake} 零分配、不加锁；
 * {@link #pump} 每秒做一次"家务"（统计快照、跟随默认设备时检查默认设备有没有换），那一次会分配少量对象。
 *
 * <h2>模式（永远不独占：远程混音和游戏声音放在同一个设备上）</h2>
 * <ol>
 *   <li>共享低延迟（IAudioClient3::InitializeSharedAudioStream）：需要 IAudioClient3、混音格式能直接用、混音采样率 = 48 kHz。
 *       <b>绝不另定引擎周期</b>（端点的引擎周期是共用的，先定的流会锁住它，主引擎的监听就会被降级）：
 *       端点已经在跑低延迟周期（GetCurrentSharedModeEnginePeriod &lt; 默认周期）就跟它一样；否则要主引擎也会要的那个周期
 *       （{@link PeriodPlan#sharedLow} + 玩家的块大小）。遇到 AUDCLNT_E_ENGINE_PERIODICITY_LOCKED 用当前周期重试一次。
 *       算出来的周期 ≥ 设备默认周期时不用这一级（没有好处），直接普通共享；</li>
 *   <li>普通共享（IAudioClient::Initialize，缓冲 {@link #SHARED_BUFFER_HNS}）：混音采样率不是 48 kHz 时请求 float32/48 kHz +
 *       AUTOCONVERTPCM（由 Windows 重采样；RemoteMix 的声源是 48 kHz 的 Opus 解码，不能改跑设备采样率）。
 *       共享低延迟一直饿、水位已经顶到缓冲时，调用者用 allowLowLatency=false 重开到这一级（缓冲更深，水位还能往上抬）。</li>
 * </ol>
 * 设备：调用者给的 Minecraft 声音设备（"" 或找不到 = eMultimedia 默认渲染设备，与 OpenAL Soft 相同）。
 */
public final class WasapiRemoteStream {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    /** RemoteMix 的采样率。 */
    public static final int MIX_RATE = 48000;
    /** 没给块大小时按主引擎的默认块（ClientConfig audio.bufferFrames 默认 128）要周期。 */
    public static final int DEFAULT_REQUEST_FRAMES = 128;
    /** 普通共享模式请求的缓冲（100 ns）：40 ms。只是上限，实际排队由水位决定。 */
    public static final long SHARED_BUFFER_HNS = 400_000L;
    /** 一次等事件的超时（毫秒）；连续超时累计到 {@link #STALL_MS} 算卡住。 */
    static final int WAIT_MS = 200, STALL_MS = 2000;
    /** 共享低延迟：水位顶到缓冲之后又饿这么多次 → {@link #REOPEN_DEEPER}。 */
    static final int DEEPEN_AFTER_STARVES_AT_CAP = 3;

    /** {@link #pump} 的返回值（正数 = 需要关掉重开；负数 = HRESULT 错误，{@link WasapiIds#deviceGone} 区分断开）。 */
    public static final int REOPEN_STALLED = 1, REOPEN_DEFAULT_CHANGED = 2, REOPEN_DEEPER = 3;

    /** 混音来源：把 frames 帧交错立体声（48 kHz）写进 out（覆盖）。渲染线程调用：必须零分配、不加锁。 */
    @FunctionalInterface
    public interface Mixer {
        void mix(float[] interleavedStereo, int frames);
    }

    /** 可选的观察者（测试钩子 / 诊断）。 */
    public interface Hook {
        /** 每次混一块之前（渲染线程，零分配）：这一块第一个样本到出声的估计（流延迟 + 排在前面的帧）。 */
        void beforeMix(long aheadMicros);

        /** 每秒一次的统计（渲染线程，家务时）。 */
        default void stats(String describe) {}
    }

    /** 统计快照（每秒一次，或打开时）。padMin/padMax 是上一个窗口里的。 */
    public record Stats(WasapiMode mode, String device, String format, int periodFrames, int bufferFrames, int fillTarget,
                        int fillFloor, int padMin, int padMax, int starves, int tooLarge, long wakes, double streamLatencyMs,
                        int rate, boolean latencyKnown, boolean bluetooth) {
        public double periodMs() { return periodFrames * 1000.0 / rate; }
        public double fillMs() { return fillTarget * 1000.0 / rate; }
        /** 设备端的延迟：max(流延迟, 一个引擎周期)——共享引擎按周期取数据，设备不报流延迟（0）时至少是一个周期。 */
        public double deviceMs() { return Math.max(streamLatencyMs, periodMs()); }
        /** 估计的输出延迟（块的第一个样本，不含端点硬件 / 蓝牙编解码）：设备端延迟 + 水位（新写的样本前面最多排着这么多）。 */
        public double latencyMs() { return deviceMs() + fillMs(); }

        public String describe() {
            return String.format(Locale.ROOT, "WASAPI %s '%s' %s period=%d (%.1f ms) buffer=%d fill=%d (floor %d) pad=[%s..%s] "
                            + "starves=%d tooLarge=%d streamLatency=%s ms latency=%.1f ms",
                    mode.label(), device, format, periodFrames, periodMs(), bufferFrames, fillTarget, fillFloor,
                    padMin == Integer.MAX_VALUE ? "-" : String.valueOf(padMin), padMax < 0 ? "-" : String.valueOf(padMax),
                    starves, tooLarge, !latencyKnown ? "?(GetStreamLatency failed; using device period)"
                            : streamLatencyMs <= 0 ? "0.0 (unreported; using device period)" : String.format(Locale.ROOT, "%.1f", streamLatencyMs),
                    latencyMs()) + (bluetooth ? " " + BLUETOOTH_NOTE : "");
        }
    }

    /** 蓝牙端点的提示（打开日志、统计、rc-test backend 行）。 */
    public static final String BLUETOOTH_NOTE = "bluetooth=true (codec/radio latency not included, typically 100-200 ms)";

    /**
     * 测试钩子 -Driffcraft.test.remoteOut 的设备选择：{@code #N} = 渲染端点枚举顺序里的第 N 个（WasapiProbe --list-only 的 #N），
     * 否则名字里包含它（不区分大小写）的第一个。空 / 没匹配 / 越界 → null。
     */
    public static String pickDevice(String spec, List<String> names) {
        if (spec == null || spec.isBlank() || names == null) return null;
        String t = spec.trim();
        if (t.startsWith("#")) {
            try {
                int i = Integer.parseInt(t.substring(1).trim());
                return i >= 0 && i < names.size() ? names.get(i) : null;
            } catch (NumberFormatException e) {
                return null;
            }
        }
        String low = t.toLowerCase(Locale.ROOT);
        for (String n : names) if (n != null && n.toLowerCase(Locale.ROOT).contains(low)) return n;
        return null;
    }

    private final WasapiApi api;
    private volatile String forced;
    private boolean bluetooth;
    private String hotPath = "";
    private LongSupplier clock = System::nanoTime;
    private volatile Hook hook;

    // ---- 打开的对象（只在输出线程）
    private boolean comInit;
    private long mmcss, event;
    private WasapiApi.Enumerator en;
    private WasapiApi.Device dev;
    private WasapiApi.Client client;
    private WasapiApi.Render render;
    private boolean started;

    // ---- 打开后的描述
    private WasapiMode mode;
    private WasapiFormat.Format fmt;
    private PeriodPlan plan;
    private int buffer, left, right;
    private long streamLatHns, latMicros;
    /** GetStreamLatency 成功了（失败时估计里不含流延迟）。 */
    private boolean latencyKnown = true;
    private String deviceName = "", deviceId, lowLatencyWhy;
    private boolean followDefault;
    private SharedFillTarget fill;
    private float[] stereo;
    private byte[] bytes;
    private ByteBuffer bb;

    // ---- 计数器（渲染线程写）
    private long wakes, nextChoreNs;
    private int padMin = Integer.MAX_VALUE, padMax = -1, tooLarge, starvesAtCap, timeouts;
    private volatile Stats stats;

    public WasapiRemoteStream(WasapiApi api) { this.api = api; }

    public void hook(Hook h) { hook = h; }

    /** 测试钩子：强制用这个设备（见 {@link #pickDevice}），优先于 Minecraft 的设备；null = 不强制。 */
    public void forceDevice(String spec) { forced = spec; }

    /**
     * 打开并开始（预填静音到水位）。失败时把已经拿到的对象全部释放并抛 {@link IllegalStateException}（消息 = 原因）。
     *
     * @param minecraftDevice Minecraft 的声音设备（"" = 系统默认，eMultimedia）
     * @param allowLowLatency false = 跳过共享低延迟，直接普通共享（共享低延迟饿到顶之后的重开）
     * @return 实际打开的设备名
     */
    public String open(String minecraftDevice, boolean allowLowLatency) {
        return open(minecraftDevice, allowLowLatency, DEFAULT_REQUEST_FRAMES);
    }

    /** @param requestFrames 主引擎会按这个块大小要共享低延迟周期（ClientConfig audio.bufferFrames）；我们要同一个 */
    public String open(String minecraftDevice, boolean allowLowLatency, int requestFrames) {
        try {
            return doOpen(minecraftDevice == null ? "" : minecraftDevice, allowLowLatency, Math.max(1, requestFrames));
        } catch (RuntimeException | Error e) {
            close();
            throw e;
        }
    }

    /** 打开失败；hr = 导致失败的 HRESULT（0 = 不是 HRESULT 引起的）。 */
    public static final class OpenFailed extends IllegalStateException {
        private final int hr;
        OpenFailed(String why, int hr) { super(why); this.hr = hr; }
        public int hr() { return hr; }
    }

    private static OpenFailed fail(String why) { return new OpenFailed(why, 0); }

    private static OpenFailed fail(String what, int hr) { return new OpenFailed(what + ": " + WasapiIds.name(hr), hr); }

    /**
     * 暂时性的打开失败（设备暂时不在 / 被独占）：重开时遇到就这一次先用 OpenAL，下次重开再试 WASAPI。
     * E_NOTFOUND（没有默认设备）、DEVICE_INVALIDATED、RESOURCES_INVALIDATED、DEVICE_IN_USE。
     */
    public static boolean transientFailure(int hr) {
        return hr == E_NOTFOUND || WasapiIds.deviceGone(hr) || hr == AUDCLNT_E_DEVICE_IN_USE;
    }

    private String doOpen(String mc, boolean allowLow, int requestFrames) {
        mode = null;
        fmt = null;
        plan = null;
        latencyKnown = true;
        int hr = api.coInitializeMta();
        if (hr < 0) throw fail("CoInitializeEx", hr);
        comInit = true;
        mmcss = api.mmcssEnter(WasapiBackend.MMCSS_TASK);
        ComResult<WasapiApi.Enumerator> er = api.createEnumerator();
        if (!er.ok()) throw fail("device enumerator", er.hr());
        en = er.value();
        ComResult<List<MMDeviceEnumerator.DeviceInfo>> lr = en.enumerate(E_RENDER);
        List<MMDeviceEnumerator.DeviceInfo> list = lr.ok() ? lr.value() : List.of();
        List<String> names = new ArrayList<>(list.size());
        for (MMDeviceEnumerator.DeviceInfo d : list) names.add(d.name());
        String hit = mc.isEmpty() ? null : DeviceNames.resolve(mc, names);
        String spec = forced;
        if (spec != null) {
            String p = pickDevice(spec, names);
            if (p != null) {
                LOG.info("Remote player audio: test hook remoteOut='{}' -> WASAPI device '{}'", spec, p);
                hit = p;
            } else {
                LOG.warn("Remote player audio: test hook remoteOut='{}' matched no WASAPI render device {}; using the normal choice", spec, names);
            }
        }
        ComResult<WasapiApi.Device> dr;
        if (hit != null && !hit.isEmpty()) {
            dr = en.device(list.get(names.indexOf(hit)).id());
            followDefault = false;
        } else {
            dr = en.defaultDevice(E_RENDER, E_MULTIMEDIA);   // OpenAL Soft（Minecraft）跟随的就是 eMultimedia
            followDefault = true;
        }
        if (!dr.ok()) throw fail("render device", dr.hr());
        dev = dr.value();
        deviceId = dev.id();
        deviceName = hit != null && !hit.isEmpty() ? hit : nameOf(list, deviceId);
        activate();
        ComResult<MixFormat> mr = client.mixFormat();
        if (!mr.ok()) throw fail("GetMixFormat", mr.hr());
        MixFormat mix = mr.value();
        ComResult<AudioClient.DevicePeriod> pr = client.devicePeriod();
        if (!pr.ok()) throw fail("GetDevicePeriod", pr.hr());
        Optional<WasapiFormat.Format> mf = mix.toFormat();
        int mask = mix.extensible() ? mix.channelMask() : 0;

        lowLatencyWhy = null;
        if (!allowLow) lowLatencyWhy = "skipped (shared-low starved at its buffer size)";
        else if (!client.hasClient3()) lowLatencyWhy = "IAudioClient3 unavailable";
        else if (mf.isEmpty()) lowLatencyWhy = "unsupported mix format " + mix;
        else if (mix.rate() != MIX_RATE) lowLatencyWhy = "mix rate " + mix.rate() + " Hz != " + MIX_RATE + " Hz";
        else {
            String err = initSharedLow(mix, mf.get(), requestFrames, PeriodPlan.hnsToFrames(pr.value().defaultHns(), mix.rate()));
            if (err != null) {
                lowLatencyWhy = err;
                client.release();
                client = null;
                activate();
            }
        }
        if (mode == null) {
            WasapiFormat.Format f;
            byte[] wf;
            int flags = AUDCLNT_STREAMFLAGS_EVENTCALLBACK;
            if (mf.isPresent() && mix.rate() == MIX_RATE) {
                f = mf.get();
                wf = mix.raw();
            } else {   // Windows 把我们的 48 kHz float 转成混音格式（采样率 + 声道布局按标准掩码）
                f = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, MIX_RATE, Math.max(1, mix.channels()));
                wf = WaveFormatExtensible.encode(f);
                flags |= WasapiBackend.AUTOCONVERT_FLAGS;
                mask = f.channelMask();
            }
            hr = client.initialize(AUDCLNT_SHAREMODE_SHARED, flags, SHARED_BUFFER_HNS, 0, wf);
            if (hr < 0) throw new OpenFailed("Initialize(shared): " + WasapiIds.name(hr)
                    + (lowLatencyWhy == null ? "" : "; shared-low: " + lowLatencyWhy), hr);
            mode = WasapiMode.SHARED;
            fmt = f;
            plan = PeriodPlan.shared(pr.value().defaultHns(), f.rate());
        }
        ComResult<Integer> bs = client.bufferSize();
        if (!bs.ok()) throw fail("GetBufferSize", bs.hr());
        buffer = Math.max(1, bs.value());
        event = api.createEvent();
        if (event == 0) throw fail("CreateEvent failed (GetLastError=" + api.lastOsError() + ")");
        hr = client.setEventHandle(event);
        if (hr < 0) throw fail("SetEventHandle", hr);
        ComResult<WasapiApi.Render> rc = client.renderClient(buffer);
        if (!rc.ok()) throw fail("GetService(IAudioRenderClient)", rc.hr());
        render = rc.value();
        ComResult<Long> sl = client.streamLatency();
        streamLatHns = sl.ok() ? sl.value() : 0;
        if (!sl.ok()) {
            latencyKnown = false;
            LOG.info("Remote player audio: GetStreamLatency failed ({}); latency estimates exclude the stream latency",
                    WasapiIds.name(sl.hr()));
        }
        long periodMicros = (long) plan.periodFrames() * 1_000_000L / fmt.rate();
        if (sl.ok() && streamLatHns <= 0)
            LOG.info("Remote player audio: stream latency unreported; using device period ({} ms)", fmt1(periodMicros / 1000.0));
        latMicros = Math.max(streamLatHns / 10, periodMicros);   // 共享引擎按周期取：至少一个周期
        bluetooth = DeviceHints.looksBluetooth(deviceName);
        hotPath = "client direct=" + client.isDirect() + " render direct=" + render.isDirect() + bindFailure();
        int[] slots = WasapiFormat.stereoSlots(fmt.channels(), mask);
        left = slots[0];
        right = slots[1];
        stereo = new float[2 * buffer];
        bytes = new byte[buffer * fmt.frameBytes()];
        bb = ByteBuffer.wrap(bytes);
        fill = new SharedFillTarget(plan.periodFrames(), buffer, fmt.rate(), clock);
        int pre = Math.min(buffer, fill.initial());
        hr = render.getBuffer(pre);
        if (hr < 0) throw fail("prefill GetBuffer", hr);
        hr = render.releaseBuffer(pre, AUDCLNT_BUFFERFLAGS_SILENT);
        if (hr < 0) throw fail("prefill ReleaseBuffer", hr);
        hr = client.start();
        if (hr < 0) throw fail("Start", hr);
        started = true;
        nextChoreNs = clock.getAsLong() + 1_000_000_000L;
        publish();
        Stats s = stats;
        LOG.info("Remote player audio output: WASAPI {} '{}' {} (mix {}) period={} frames ({} ms) buffer={} fill={} streamLatency={} ms "
                        + "-> est. output latency {} ms (max(stream latency, period) + fill){}{}; hot path: {}{}",
                mode.label(), deviceName, s.format(), mix, plan.periodFrames(), fmt1(s.periodMs()), buffer, fill.target(),
                fmt1(s.streamLatencyMs()), fmt1(s.latencyMs()), followDefault ? " (following the default device)" : "",
                lowLatencyWhy == null || mode == WasapiMode.SHARED_LOW ? "" : " (shared-low: " + lowLatencyWhy + ")",
                hotPath, bluetooth ? "; " + BLUETOOTH_NOTE : "");
        return deviceName;
    }

    private String bindFailure() {
        String f;
        try { f = api.hotBindingFailure(); } catch (Throwable t) { f = String.valueOf(t); }
        return f == null ? "" : " (binding failure: " + f + ")";
    }

    private void activate() {
        ComResult<WasapiApi.Client> cr = dev.activate();
        if (!cr.ok()) throw fail("activate", cr.hr());
        client = cr.value();
    }

    /**
     * 共享低延迟；返回 null = 成功，否则原因（客户端要换新的再试普通共享）。不另定引擎周期：
     * 端点已经在跑低延迟（当前引擎周期 &lt; 默认周期）就用当前周期，否则按主引擎的块大小算（两边算出同一个周期）。
     */
    private String initSharedLow(MixFormat mix, WasapiFormat.Format f, int requestFrames, int defaultFrames) {
        ComResult<AudioClient.EnginePeriod> ep = client.sharedModeEnginePeriod(mix.raw());
        if (!ep.ok()) return "GetSharedModeEnginePeriod: " + WasapiIds.name(ep.hr());
        AudioClient.EnginePeriod e = ep.value();
        int def = Math.max(1, Math.min(defaultFrames, e.defaultFrames() > 0 ? e.defaultFrames() : defaultFrames));
        int period;
        ComResult<Integer> cur = client.currentSharedModeEnginePeriod();
        if (cur.ok() && cur.value() > 0 && cur.value() < def) period = cur.value();   // 别人（多半是主引擎）已经定了低延迟周期：跟它一样
        else period = PeriodPlan.sharedLow(e.fundamentalFrames(), e.minFrames(), e.maxFrames(), requestFrames, mix.rate()).periodFrames();
        if (period >= def) return "shared-low period " + period + " frames is not below the default period " + def;
        int hr = client.initializeSharedAudioStream(AUDCLNT_STREAMFLAGS_EVENTCALLBACK, period, mix.raw());
        if (hr == AUDCLNT_E_ENGINE_PERIODICITY_LOCKED) {   // 刚好有别的流先定了别的周期：用它的周期重试一次
            ComResult<Integer> now = client.currentSharedModeEnginePeriod();
            if (now.ok() && now.value() > 0 && now.value() != period && now.value() < def) {
                client.release();
                client = null;
                activate();
                period = now.value();
                hr = client.initializeSharedAudioStream(AUDCLNT_STREAMFLAGS_EVENTCALLBACK, period, mix.raw());
            }
        }
        if (hr < 0) return "InitializeSharedAudioStream(" + period + " frames): " + WasapiIds.name(hr);
        PeriodPlan p = new PeriodPlan(WasapiMode.SHARED_LOW, mix.rate(), period, 2 * period, 0);
        ComResult<Integer> after = client.currentSharedModeEnginePeriod();
        if (after.ok() && after.value() > 0 && after.value() != period)
            p = new PeriodPlan(WasapiMode.SHARED_LOW, mix.rate(), after.value(), 2 * after.value(), 0);
        mode = WasapiMode.SHARED_LOW;
        fmt = f;
        plan = p;
        return null;
    }

    private static String nameOf(List<MMDeviceEnumerator.DeviceInfo> list, String id) {
        for (MMDeviceEnumerator.DeviceInfo d : list) if (d.id().equals(id)) return d.name();
        return "";
    }

    private static String fmt1(double v) { return String.format(Locale.ROOT, "%.1f", v); }

    // ================================================================ 渲染线程

    /**
     * 等一次渲染事件（最多 {@link #WAIT_MS}）并补数据。返回 S_OK、需要重开的原因（{@link #REOPEN_STALLED} 等，正数），
     * 或第一个失败的 HRESULT（负数；AUDCLNT_E_DEVICE_INVALIDATED / RESOURCES_INVALIDATED = 断开）。
     */
    public int pump(Mixer m) {
        int w = api.waitForSingleObject(event, WAIT_MS);
        if (w == WAIT_OBJECT_0) {
            timeouts = 0;
            int hr = renderWake(m);
            if (hr < 0) return hr;
        } else if (w == WAIT_TIMEOUT) {
            int hr = client.currentPadding();   // 拔掉的设备常常是事件不再来：探测一次
            if (hr < 0) return hr;
            if (++timeouts * WAIT_MS >= STALL_MS) return REOPEN_STALLED;
        } else {
            return w < 0 ? w : E_FAIL_WAIT;
        }
        if (mode == WasapiMode.SHARED_LOW && starvesAtCap >= DEEPEN_AFTER_STARVES_AT_CAP) return REOPEN_DEEPER;
        long now = clock.getAsLong();
        if (now - nextChoreNs >= 0) {
            nextChoreNs = now + 1_000_000_000L;
            publish();
            Hook h = hook;
            if (h != null) h.stats(stats.describe());
            if (followDefault && defaultChanged()) return REOPEN_DEFAULT_CHANGED;
        }
        return S_OK;
    }

    /** WaitForSingleObject 返回了意料之外的值（不是 WAIT_FAILED）。 */
    static final int E_FAIL_WAIT = 0x80004005;

    /** 一次渲染唤醒：GetCurrentPadding → 水位 → GetBuffer → 混音 → 转格式 → ReleaseBuffer。零分配、不加锁。 */
    int renderWake(Mixer m) {
        wakes++;
        int hr = client.currentPadding();
        if (hr < 0) return hr;
        int pad = client.paddingFrames();
        if (pad < padMin) padMin = pad;
        if (pad > padMax) padMax = pad;
        boolean wasAtCap = fill.atCap();
        int n = fill.framesToWrite(pad);
        if (pad <= 0 && wasAtCap) starvesAtCap++;
        if (n <= 0) return S_OK;
        if (n > buffer) n = buffer;
        Hook h = hook;   // 在 GetBuffer 之前：钩子出什么事都不会夹在 GetBuffer / ReleaseBuffer 中间
        if (h != null) {
            try { h.beforeMix(latMicros + (long) pad * 1_000_000L / fmt.rate()); } catch (Throwable ignored) { /* 只是诊断 */ }
        }
        hr = render.getBuffer(n);
        if (hr == AUDCLNT_E_BUFFER_TOO_LARGE) {   // 唤醒和引擎差了一点：这次不写，下次补上
            tooLarge++;
            return S_OK;
        }
        if (hr < 0) return hr;
        boolean ok = false;
        try {   // 已经 GetBuffer 了：无论如何都要 ReleaseBuffer（出错就按静音放掉这一块）
            try {
                m.mix(stereo, n);
            } catch (Throwable t) {
                Arrays.fill(stereo, 0, 2 * n, 0f);
            }
            WasapiFormat.fromStereo(stereo, bb, 0, fmt, n, left, right);
            render.write(bytes, n * fmt.frameBytes());
            ok = true;
        } finally {
            hr = render.releaseBuffer(n, ok ? 0 : AUDCLNT_BUFFERFLAGS_SILENT);
        }
        return hr < 0 ? hr : S_OK;
    }

    /** 跟随默认设备时：eMultimedia 默认渲染设备是不是换了（家务里调，会分配）。没有默认设备时 false（流自己会失效）。 */
    boolean defaultChanged() {
        ComResult<WasapiApi.Device> d = en.defaultDevice(E_RENDER, E_MULTIMEDIA);
        if (!d.ok()) return false;
        try {
            String id = d.value().id();
            return id != null && deviceId != null && !id.equals(deviceId);
        } finally {
            d.value().release();
        }
    }

    private void publish() {
        stats = new Stats(mode, deviceName, fmt.kind().name().toLowerCase(Locale.ROOT) + " " + fmt.channels() + "ch " + fmt.rate() + "Hz",
                plan.periodFrames(), buffer, fill.target(), fill.floor(), padMin, padMax, fill.starves(), tooLarge, wakes,
                streamLatHns / 10_000.0, fmt.rate(), latencyKnown, bluetooth);
        padMin = Integer.MAX_VALUE;
        padMax = -1;
    }

    // ================================================================ 关闭

    /** Stop → Release 服务 → Release 客户端 → CloseHandle → Release 设备 / 枚举器 → 退出 MMCSS → CoUninitialize。幂等。 */
    public void close() {
        if (started && client != null) {
            try { client.stop(); } catch (Throwable ignored) { /* 尽力 */ }
        }
        started = false;
        if (render != null) { render.release(); render = null; }
        if (client != null) { client.release(); client = null; }
        if (event != 0) { api.closeHandle(event); event = 0; }
        if (dev != null) { dev.release(); dev = null; }
        if (en != null) { en.release(); en = null; }
        if (mmcss != 0) { api.mmcssLeave(mmcss); mmcss = 0; }
        if (comInit) { api.coUninitialize(); comInit = false; }
    }

    // ================================================================ 状态

    /** 最近的统计快照（打开前为 null）。任意线程。 */
    public Stats stats() { return stats; }

    /**
     * 新写进去的一块到出声的估计（微秒）= max(流延迟, 设备周期) + 水位（与 {@link Stats#latencyMs()} 同一算法）；
     * 没打开为 −1。渲染线程调，零分配。
     */
    public long outputLatencyMicros() {
        SharedFillTarget f = fill;
        WasapiFormat.Format ft = fmt;
        if (f == null || ft == null || ft.rate() <= 0) return -1;
        return latMicros + (long) f.target() * 1_000_000L / ft.rate();
    }

    public WasapiMode mode() { return mode; }

    public WasapiFormat.Format format() { return fmt; }

    public int bufferFrames() { return buffer; }

    public int periodFrames() { return plan == null ? 0 : plan.periodFrames(); }

    /** 端点名看起来是蓝牙耳机（{@link DeviceHints#looksBluetooth}）。 */
    public boolean bluetooth() { return bluetooth; }

    /** "client direct=.. render direct=..[ (binding failure: ..)]"（打开后）。 */
    public String hotPath() { return hotPath; }

    /** 渲染唤醒次数（渲染线程写；同一线程读）。 */
    public long wakes() { return wakes; }

    public boolean followsDefault() { return followDefault; }

    /** 共享低延迟没用上的原因（null = 用上了，或没试）。 */
    public String lowLatencyWhy() { return lowLatencyWhy; }

    /** 测试用。 */
    SharedFillTarget fill() { return fill; }

    int starvesAtCap() { return starvesAtCap; }

    int stereoLeft() { return left; }

    int stereoRight() { return right; }

    void clockForTest(LongSupplier c) {
        clock = c;
        if (fill != null) fill.clockForTest(c);
    }
}
