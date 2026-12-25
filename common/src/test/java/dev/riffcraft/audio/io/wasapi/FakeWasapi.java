package dev.riffcraft.audio.io.wasapi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;

/**
 * 假 WASAPI 绑定层：记录每种对象的获取/释放（以及在哪个线程上释放）、调用顺序，可按"故障点"注入 HRESULT。
 * 故障点名字：createEnumerator、enumerate:capture、device:capture、activate:render、mixFormat:capture、
 * devicePeriod:render、enginePeriod:capture、isFormatSupported:capture、initialize:capture:exclusive|shared-low|shared、
 * bufferSize:render、getService:capture、setEvent:render、start:render、createEvent。每个故障点可设"只失败 N 次"。
 *
 * <p>和真 WASAPI 一样检查调用顺序：Initialize 之前 SetEventHandle / GetService → AUDCLNT_E_NOT_INITIALIZED；
 * 事件驱动流没设事件就 Start → AUDCLNT_E_EVENTHANDLE_NOT_SET；渲染 GetBuffer 超过空闲帧数 → AUDCLNT_E_BUFFER_TOO_LARGE。
 */
public final class FakeWasapi implements WasapiApi {
    public enum Kind { COM, ENUMERATOR, DEVICE, CLIENT, CAPTURE, RENDER, EVENT, MMCSS }

    // ---- 配置 ----
    volatile int coInitHr = S_OK;
    /** 前 N 次 CoInitializeEx 返回 RPC_E_CHANGED_MODE。 */
    volatile int changedModeTimes;
    final Map<String, Integer> failHr = new HashMap<>();
    final Map<String, Integer> failTimes = new HashMap<>();
    public volatile boolean client3 = true;
    /** >0：第一次独占 Initialize（每侧）返回 BUFFER_SIZE_NOT_ALIGNED，GetBufferSize 给这个帧数。 */
    volatile int alignedFrames;
    long minPeriodHns = 30000, defaultPeriodHns = 100000;
    /** 渲染设备的最小周期（-1 = 同 minPeriodHns）。 */
    long renderMinPeriodHns = -1;
    AudioClient.EnginePeriod engine = new AudioClient.EnginePeriod(480, 48, 128, 480);
    /** >0：InitializeSharedAudioStream 之后引擎实际用的周期（别的程序先定了更大的周期）。 */
    volatile int actualSharedPeriod;
    public volatile MixFormat captureMix = mix(48000, 2), renderMix = mix(48000, 2);
    /** 独占模式支持的格式种类与采样率（空 = 全不支持）。 */
    public volatile java.util.Set<WasapiFormat.Kind> exclusiveKinds = java.util.EnumSet.of(WasapiFormat.Kind.INT24_IN_32, WasapiFormat.Kind.INT16);
    volatile java.util.Set<Integer> exclusiveRates = java.util.Set.of(48000);
    /** 采集独占支持的采样率（null = 同 exclusiveRates）。 */
    volatile java.util.Set<Integer> captureExclusiveRates;
    public final List<MMDeviceEnumerator.DeviceInfo> captureDevices = Collections.synchronizedList(new ArrayList<>(List.of(
            new MMDeviceEnumerator.DeviceInfo("cap-0", "Microphone (Realtek)"),
            new MMDeviceEnumerator.DeviceInfo("cap-1", "Microphone (JAM BUDDY II)"))));
    public final List<MMDeviceEnumerator.DeviceInfo> renderDevices = Collections.synchronizedList(new ArrayList<>(List.of(
            new MMDeviceEnumerator.DeviceInfo("ren-0", "Speakers (Realtek)"),
            new MMDeviceEnumerator.DeviceInfo("ren-1", "Speakers (JAM BUDDY II)"))));

    /** eMultimedia 的默认渲染设备 id（null = 与 eConsole 相同的 "ren-0"）。 */
    public volatile String multimediaDefaultRender;
    /** defaultDevice 每次调用用的 role（-1 = 不带 role 的旧接口）。 */
    public final List<Integer> defaultRoles = Collections.synchronizedList(new ArrayList<>());

    /** 0 = 交替触发采集/渲染事件（渲染前睡 1 ms），1 = 超时，2 = 阻塞到 {@link #unblock}。 */
    public volatile int waitMode;
    final CountDownLatch unblock = new CountDownLatch(1);
    public volatile int captureHr = S_OK, renderHr = S_OK;
    /** 非 null：采集独占时每个包的标志（例如 DATA_DISCONTINUITY = 像 iVCam 那样独占时每包都丢数据；共享时照旧 SILENT）。 */
    public volatile Integer exclusiveCaptureFlags;
    volatile boolean mmcssWorks = true;
    /** createEnumerator / enumerate 开头调用（测试里用来改状态、阻塞、检查锁文件）。 */
    public volatile Runnable onCreateEnumerator, onEnumerate;

    // ---- 记录 ----
    final Map<Kind, AtomicInteger> acquired = new EnumMap<>(Kind.class), released = new EnumMap<>(Kind.class);
    final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    final Map<Kind, java.util.Set<String>> releaseThreads = new EnumMap<>(Kind.class);
    public final List<FakeClient> clients = Collections.synchronizedList(new ArrayList<>());
    final AtomicInteger waits = new AtomicInteger();
    public final AtomicInteger enumerators = new AtomicInteger();
    volatile long waitedH0, waitedH1;
    final AtomicInteger captureEventWakes = new AtomicInteger();
    volatile String coInitThread, coUninitThread;
    final List<String> coInitThreads = Collections.synchronizedList(new ArrayList<>());
    private int wakeToggle;

    public FakeWasapi() {
        for (Kind k : Kind.values()) {
            acquired.put(k, new AtomicInteger());
            released.put(k, new AtomicInteger());
            releaseThreads.put(k, Collections.synchronizedSet(new java.util.HashSet<>()));
        }
    }

    public static MixFormat mix(int rate, int ch) {
        return MixFormat.parse(WaveFormatExtensible.encode(WasapiFormat.of(WasapiFormat.Kind.FLOAT32, rate, ch)));
    }

    public void fail(String point, int hr) { synchronized (this) { failHr.put(point, hr); failTimes.remove(point); } }

    public void clearFail(String point) { synchronized (this) { failHr.remove(point); failTimes.remove(point); } }

    void failTimes(String point, int hr, int times) { synchronized (this) { failHr.put(point, hr); failTimes.put(point, times); } }

    private synchronized int check(String point) {
        Integer hr = failHr.get(point);
        if (hr == null) return S_OK;
        Integer t = failTimes.get(point);
        if (t != null) {
            if (t <= 0) return S_OK;
            failTimes.put(point, t - 1);
        }
        return hr;
    }

    private void acq(Kind k) { acquired.get(k).incrementAndGet(); }

    private void rel(Kind k) {
        released.get(k).incrementAndGet();
        releaseThreads.get(k).add(Thread.currentThread().getName());
    }

    public int live(Kind k) { return acquired.get(k).get() - released.get(k).get(); }

    public int totalLive() {
        int n = 0;
        for (Kind k : Kind.values()) n += Math.abs(live(k));
        return n;
    }

    public String balance() {
        StringBuilder sb = new StringBuilder();
        for (Kind k : Kind.values()) sb.append(k).append('=').append(acquired.get(k)).append('/').append(released.get(k)).append(' ');
        return sb.toString();
    }

    private static String side(int flow) { return flow == E_CAPTURE ? "capture" : "render"; }

    // ---- WasapiApi ----
    @Override public int coInitializeMta() {
        coInitThreads.add(Thread.currentThread().getName());
        synchronized (this) {
            if (changedModeTimes > 0) { changedModeTimes--; return RPC_E_CHANGED_MODE; }
        }
        int hr = coInitHr;
        if (hr >= 0) { acq(Kind.COM); coInitThread = Thread.currentThread().getName(); }
        return hr;
    }

    @Override public void coUninitialize() { rel(Kind.COM); coUninitThread = Thread.currentThread().getName(); }

    /** createEvent 失败后 lastOsError() 给的值（像 GetLastError）。 */
    public volatile int createEventOsError;
    private volatile int lastOsError;

    @Override public int lastOsError() { return lastOsError; }

    @Override public long createEvent() {
        if (check("createEvent") < 0) { lastOsError = createEventOsError; return 0; }
        acq(Kind.EVENT);
        return 1000 + acquired.get(Kind.EVENT).get();
    }

    @Override public void closeHandle(long handle) { if (handle != 0) { rel(Kind.EVENT); calls.add("CloseHandle"); } }

    /** 远程混音输出流（一个事件）：waitMode 1 = 超时；否则睡 1 ms 后事件到。 */
    @Override public int waitForSingleObject(long handle, int timeoutMs) {
        waits.incrementAndGet();
        if (waitMode == 1) return WAIT_TIMEOUT;
        try { Thread.sleep(1); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return WAIT_OBJECT_0;
    }

    /**
     * 像真 WASAPI 一样把端点的引擎周期锁住：某个设备上有 IAudioClient3 流用周期 P 初始化着，别的流再要不同的周期 →
     * AUDCLNT_E_ENGINE_PERIODICITY_LOCKED；初始化之前的 GetCurrentSharedModeEnginePeriod 返回锁着的周期（没锁 = 默认周期）。
     */
    public volatile boolean enginePeriodLocking;
    /** 设备 id → {周期, 持有的流数}。 */
    final Map<String, int[]> engineLocks = new HashMap<>();
    /** GetStreamLatency 的 HRESULT（失败时不给值）。 */
    public volatile int streamLatencyHr = S_OK;
    /** GetStreamLatency 给的值（100 ns；默认 1 ms）。 */
    public volatile long streamLatencyHns = 10000L;

    /** ≥ 0：共享渲染的 GetCurrentPadding 用这个值（模拟引擎取走了多少）；-1 = 缓冲的一半。 */
    public volatile int renderPadding = -1;
    /** true = 采集每次送满一个缓冲，渲染不会断流（像真声卡：采集正常、只是渲染取得太慢）；false = 每包 48 帧，会欠载。 */
    public volatile boolean captureKeepsUp;
    /** 渲染写进去的非静音帧数（ReleaseBuffer 计）。 */
    public final java.util.concurrent.atomic.AtomicLong renderedFrames = new java.util.concurrent.atomic.AtomicLong();

    @Override public int waitForTwo(long h0, long h1, int timeoutMs) {
        waits.incrementAndGet();
        waitedH0 = h0;
        waitedH1 = h1;
        switch (waitMode) {
            case 1:
                return WAIT_TIMEOUT;
            case 2:
                try { unblock.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return WAIT_OBJECT_0 + 1;
            default:
                if ((wakeToggle++ & 1) == 0) { captureEventWakes.incrementAndGet(); return WAIT_OBJECT_0; }
                try { Thread.sleep(1); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return WAIT_OBJECT_0 + 1;
        }
    }

    @Override public long mmcssEnter(String task) {
        if (!mmcssWorks) return 0;
        acq(Kind.MMCSS);
        calls.add("mmcssEnter:" + task);
        return 77;
    }

    @Override public void mmcssLeave(long handle) { if (handle != 0) { rel(Kind.MMCSS); calls.add("mmcssLeave"); } }

    @Override public ComResult<Enumerator> createEnumerator() {
        enumerators.incrementAndGet();
        Runnable r = onCreateEnumerator;
        if (r != null) r.run();
        int hr = check("createEnumerator");
        if (hr < 0) return ComResult.fail(hr);
        acq(Kind.ENUMERATOR);
        return ComResult.of(S_OK, new FakeEnumerator());
    }

    @Override public String hotBindingFailure() { return null; }

    final class FakeEnumerator implements Enumerator {
        boolean rel;
        @Override public ComResult<List<MMDeviceEnumerator.DeviceInfo>> enumerate(int flow) {
            Runnable r = onEnumerate;
            if (r != null) r.run();
            int hr = check("enumerate:" + side(flow));
            if (hr < 0) return ComResult.fail(hr);
            synchronized (captureDevices) {
                synchronized (renderDevices) {
                    return ComResult.of(S_OK, List.copyOf(flow == E_CAPTURE ? captureDevices : renderDevices));
                }
            }
        }
        @Override public ComResult<Device> defaultDevice(int flow) {
            defaultRoles.add(-1);
            return defaultFor(flow, E_CONSOLE);
        }
        @Override public ComResult<Device> defaultDevice(int flow, int role) {
            defaultRoles.add(role);
            return defaultFor(flow, role);
        }
        private ComResult<Device> defaultFor(int flow, int role) {
            int hr = check("device:" + side(flow));
            if (hr < 0) return ComResult.fail(hr);
            acq(Kind.DEVICE);
            String mm = multimediaDefaultRender;
            String id = flow == E_CAPTURE ? "cap-0" : role == E_MULTIMEDIA && mm != null ? mm : "ren-0";
            return ComResult.of(S_OK, new FakeDevice(flow, id));
        }
        @Override public ComResult<Device> device(String id) {
            int flow = id.startsWith("cap") ? E_CAPTURE : E_RENDER;
            int hr = check("device:" + side(flow));
            if (hr < 0) return ComResult.fail(hr);
            acq(Kind.DEVICE);
            return ComResult.of(S_OK, new FakeDevice(flow, id));
        }
        @Override public void release() { if (!rel) { rel = true; rel(Kind.ENUMERATOR); } }
    }

    final class FakeDevice implements Device {
        final int flow;
        final String id;
        boolean rel;
        FakeDevice(int flow, String id) { this.flow = flow; this.id = id; }
        @Override public String id() { return id; }
        @Override public ComResult<Client> activate() {
            int hr = check("activate:" + side(flow));
            if (hr < 0) return ComResult.fail(hr);
            acq(Kind.CLIENT);
            FakeClient c = new FakeClient(flow, id);
            clients.add(c);
            return ComResult.of(S_OK, c);
        }
        @Override public void release() { if (!rel) { rel = true; rel(Kind.DEVICE); } }
    }

    public final class FakeClient implements Client {
        final int flow;
        final String deviceId;
        volatile boolean rel, started, initialized, holdsLock;
        volatile String initMode;
        long bufferHns, periodHns;
        int sharedLowFrames, flags, bufferFrames, period;
        byte[] format;
        long event;
        FakeClient(int flow, String deviceId) { this.flow = flow; this.deviceId = deviceId; }
        String side() { return FakeWasapi.side(flow); }
        MixFormat mixF() { return flow == E_CAPTURE ? captureMix : renderMix; }
        long minHns() { return flow == E_RENDER && renderMinPeriodHns > 0 ? renderMinPeriodHns : minPeriodHns; }
        int rate() { return format == null ? 0 : MixFormat.parse(format).rate(); }

        @Override public boolean hasClient3() { return client3; }
        @Override public int isFormatSupportedExclusive(byte[] f) {
            int hr = check("isFormatSupported:" + side());
            if (hr < 0) return hr;
            MixFormat m = MixFormat.parse(f);
            WasapiFormat.Format ff = m.toFormat().orElse(null);
            java.util.Set<Integer> rates = flow == E_CAPTURE && captureExclusiveRates != null ? captureExclusiveRates : exclusiveRates;
            return ff != null && exclusiveKinds.contains(ff.kind()) && rates.contains(ff.rate()) ? S_OK : AUDCLNT_E_UNSUPPORTED_FORMAT;
        }
        @Override public ComResult<MixFormat> mixFormat() {
            int hr = check("mixFormat:" + side());
            return hr < 0 ? ComResult.fail(hr) : ComResult.of(S_OK, mixF());
        }
        @Override public ComResult<AudioClient.DevicePeriod> devicePeriod() {
            int hr = check("devicePeriod:" + side());
            return hr < 0 ? ComResult.fail(hr) : ComResult.of(S_OK, new AudioClient.DevicePeriod(defaultPeriodHns, minHns()));
        }
        @Override public ComResult<AudioClient.EnginePeriod> sharedModeEnginePeriod(byte[] f) {
            if (!client3) return ComResult.fail(E_NOINTERFACE);
            int hr = check("enginePeriod:" + side());
            return hr < 0 ? ComResult.fail(hr) : ComResult.of(S_OK, engine);
        }
        @Override public ComResult<Integer> currentSharedModeEnginePeriod() {
            if (!client3) return ComResult.fail(E_NOINTERFACE);
            if (initialized) return ComResult.of(S_OK, period);
            if (!enginePeriodLocking) return ComResult.fail(AUDCLNT_E_NOT_INITIALIZED);
            synchronized (engineLocks) {
                int[] l = engineLocks.get(deviceId);
                return ComResult.of(S_OK, l != null ? l[0] : engine.defaultFrames());
            }
        }
        @Override public int initialize(int shareMode, int streamFlags, long bufHns, long perHns, byte[] f) {
            String mode = shareMode == AUDCLNT_SHAREMODE_EXCLUSIVE ? "exclusive" : "shared";
            calls.add("Initialize:" + side() + ":" + mode + ":" + bufHns + ":" + perHns);
            if (initialized) return 0x88890002; // AUDCLNT_E_ALREADY_INITIALIZED
            int hr = check("initialize:" + side() + ":" + mode);
            if (hr < 0) return hr;
            if (shareMode == AUDCLNT_SHAREMODE_EXCLUSIVE && alignedFrames > 0 && !alignedUsed(this)) {
                bufferFrames = alignedFrames;
                return AUDCLNT_E_BUFFER_SIZE_NOT_ALIGNED;
            }
            initialized = true;
            initMode = mode;
            bufferHns = bufHns;
            periodHns = perHns;
            flags = streamFlags;
            format = f.clone();
            int rate = rate();
            if (mode.equals("exclusive")) { bufferFrames = (int) Math.round(perHns * rate / 1e7); period = bufferFrames; }
            else { period = (int) Math.round(defaultPeriodHns * rate / 1e7); bufferFrames = period * 2; }
            return S_OK;
        }
        @Override public int initializeSharedAudioStream(int streamFlags, int periodFrames, byte[] f) {
            calls.add("InitializeShared:" + side() + ":" + periodFrames);
            if (!client3) return E_NOINTERFACE;
            if (initialized) return 0x88890002;
            int hr = check("initialize:" + side() + ":shared-low");
            if (hr < 0) return hr;
            if (enginePeriodLocking) {
                synchronized (engineLocks) {
                    int[] l = engineLocks.get(deviceId);
                    if (l != null && l[0] != periodFrames) { calls.add("Locked:" + side() + ":" + periodFrames); return AUDCLNT_E_ENGINE_PERIODICITY_LOCKED; }
                    if (l == null) engineLocks.put(deviceId, new int[]{periodFrames, 1}); else l[1]++;
                    holdsLock = true;
                }
            }
            initialized = true;
            initMode = "shared-low";
            sharedLowFrames = periodFrames;
            period = actualSharedPeriod > 0 ? actualSharedPeriod : periodFrames;
            flags = streamFlags;
            format = f.clone();
            bufferFrames = period * 2;
            return S_OK;
        }
        @Override public ComResult<Integer> bufferSize() {
            int hr = check("bufferSize:" + side());
            if (hr < 0) return ComResult.fail(hr);
            if (bufferFrames == 0) return ComResult.fail(AUDCLNT_E_NOT_INITIALIZED);
            return ComResult.of(S_OK, bufferFrames);
        }
        @Override public ComResult<Long> streamLatency() {
            int hr = streamLatencyHr;
            return hr < 0 ? ComResult.fail(hr) : ComResult.of(S_OK, streamLatencyHns);
        }
        @Override public int setEventHandle(long h) {
            if (!initialized) return AUDCLNT_E_NOT_INITIALIZED;
            int hr = check("setEvent:" + side());
            if (hr < 0) return hr;
            event = h;
            return S_OK;
        }
        @Override public int start() {
            calls.add("Start:" + side());
            if (!initialized) return AUDCLNT_E_NOT_INITIALIZED;
            if ((flags & AUDCLNT_STREAMFLAGS_EVENTCALLBACK) != 0 && event == 0) return AUDCLNT_E_EVENTHANDLE_NOT_SET;
            int hr = check("start:" + side());
            if (hr < 0) return hr;
            started = true;
            return S_OK;
        }
        @Override public int stop() { calls.add("Stop:" + side()); started = false; return S_OK; }
        @Override public int reset() { calls.add("Reset:" + side()); return S_OK; }
        @Override public int currentPadding() { return renderHr; }
        @Override public int paddingFrames() { return padding(); }
        int padding() {
            if (!started || "exclusive".equals(initMode)) return 0;
            int p = renderPadding;
            return p >= 0 ? Math.min(p, bufferFrames) : bufferFrames / 2;
        }
        @Override public ComResult<Capture> captureClient(int maxFrames) {
            if (!initialized) return ComResult.fail(AUDCLNT_E_NOT_INITIALIZED);
            int hr = check("getService:capture");
            if (hr < 0) return ComResult.fail(hr);
            acq(Kind.CAPTURE);
            return ComResult.of(S_OK, new FakeCapture(this));
        }
        @Override public ComResult<Render> renderClient(int maxFrames) {
            if (!initialized) return ComResult.fail(AUDCLNT_E_NOT_INITIALIZED);
            int hr = check("getService:render");
            if (hr < 0) return ComResult.fail(hr);
            acq(Kind.RENDER);
            return ComResult.of(S_OK, new FakeRender(this));
        }
        @Override public boolean isDirect() { return true; }
        @Override public void release() {
            if (rel) return;
            rel = true;
            if (holdsLock) {
                synchronized (engineLocks) {
                    int[] l = engineLocks.get(deviceId);
                    if (l != null && --l[1] <= 0) engineLocks.remove(deviceId);
                }
                holdsLock = false;
            }
            calls.add("Release:client:" + side());
            rel(Kind.CLIENT);
        }
    }

    private final java.util.Set<Object> alignedSeen = Collections.synchronizedSet(new java.util.HashSet<>());

    /** 第一次独占 Initialize（每一侧各一次）返回未对齐，之后的（重新激活的客户端）成功。 */
    private synchronized boolean alignedUsed(FakeClient c) {
        return !alignedSeen.add(c.side());
    }

    final class FakeCapture implements Capture {
        final FakeClient client;
        boolean rel, pending;
        int n;
        FakeCapture(FakeClient c) { client = c; }
        /** 每次问：第一次有一个包，第二次没有。 */
        @Override public int getNextPacketSize() { pending = (n++ & 1) == 0; return captureHr; }
        @Override public int nextPacketFrames() { return pending ? frames() : 0; }
        @Override public int getBuffer() { return captureHr; }
        @Override public int frames() { return captureKeepsUp ? client.bufferFrames : 48; }
        @Override public int flags() {
            Integer x = exclusiveCaptureFlags;
            return x != null && "exclusive".equals(client.initMode) ? x : AUDCLNT_BUFFERFLAGS_SILENT;
        }
        @Override public void copy(byte[] dst, int bytes) {}
        @Override public int releaseBuffer(int frames) { return S_OK; }
        @Override public boolean isDirect() { return true; }
        @Override public void release() { if (!rel) { rel = true; calls.add("Release:capture"); rel(Kind.CAPTURE); } }
    }

    final class FakeRender implements Render {
        final FakeClient client;
        boolean rel;
        int prefilled;
        FakeRender(FakeClient c) { client = c; }
        @Override public int getBuffer(int frames) {
            if (renderHr < 0) return renderHr;
            if (frames > client.bufferFrames - client.padding()) return AUDCLNT_E_BUFFER_TOO_LARGE;
            return S_OK;
        }
        @Override public void write(byte[] src, int bytes) {}
        @Override public int releaseBuffer(int frames, int flags) {
            if (flags == AUDCLNT_BUFFERFLAGS_SILENT) { prefilled += frames; calls.add("Prefill:" + frames); }
            else renderedFrames.addAndGet(frames);
            return S_OK;
        }
        @Override public boolean isDirect() { return true; }
        @Override public void release() { if (!rel) { rel = true; calls.add("Release:render"); rel(Kind.RENDER); } }
    }

    FakeClient client(String side, int index) {
        int n = 0;
        synchronized (clients) {
            for (FakeClient c : clients) if (c.side().equals(side) && n++ == index) return c;
        }
        return null;
    }

    /** 最后一个已初始化的客户端（探测用、失败后释放的不算）。 */
    public FakeClient lastClient(String side) {
        FakeClient last = null;
        synchronized (clients) {
            for (FakeClient c : clients) if (c.side().equals(side) && c.initialized) last = c;
        }
        return last;
    }
}
