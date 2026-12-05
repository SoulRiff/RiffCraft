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
 * devicePeriod:render、enginePeriod:capture、initialize:capture:exclusive|shared-low|shared、bufferSize:render、
 * getService:capture、setEvent:render、start:render、createEvent。每个故障点可设"只失败 N 次"。
 */
public final class FakeWasapi implements WasapiApi {
    enum Kind { COM, ENUMERATOR, DEVICE, CLIENT, CAPTURE, RENDER, EVENT, MMCSS }

    // ---- 配置 ----
    volatile int coInitHr = S_OK;
    volatile boolean changedModeOnce;
    final Map<String, Integer> failHr = new HashMap<>();
    final Map<String, Integer> failTimes = new HashMap<>();
    volatile boolean client3 = true;
    /** >0：第一次独占 Initialize 返回 BUFFER_SIZE_NOT_ALIGNED，GetBufferSize 给这个帧数。 */
    volatile int alignedFrames;
    long minPeriodHns = 30000, defaultPeriodHns = 100000;
    AudioClient.EnginePeriod engine = new AudioClient.EnginePeriod(480, 48, 128, 480);
    MixFormat captureMix = mix(48000, 2), renderMix = mix(48000, 2);
    /** 独占模式支持的格式种类（空 = 全不支持）。 */
    java.util.Set<WasapiFormat.Kind> exclusiveKinds = java.util.EnumSet.of(WasapiFormat.Kind.INT24_IN_32, WasapiFormat.Kind.INT16);
    final List<MMDeviceEnumerator.DeviceInfo> captureDevices = new ArrayList<>(List.of(
            new MMDeviceEnumerator.DeviceInfo("cap-0", "Microphone (Realtek)"),
            new MMDeviceEnumerator.DeviceInfo("cap-1", "Microphone (JAM BUDDY II)")));
    final List<MMDeviceEnumerator.DeviceInfo> renderDevices = new ArrayList<>(List.of(
            new MMDeviceEnumerator.DeviceInfo("ren-0", "Speakers (Realtek)"),
            new MMDeviceEnumerator.DeviceInfo("ren-1", "Speakers (JAM BUDDY II)")));

    /** 0 = 立即触发（睡 1 ms），1 = 超时，2 = 阻塞到 {@link #unblock}。 */
    public volatile int waitMode;
    final CountDownLatch unblock = new CountDownLatch(1);
    public volatile int captureHr = S_OK, renderHr = S_OK;
    volatile boolean mmcssWorks = true;

    // ---- 记录 ----
    final Map<Kind, AtomicInteger> acquired = new EnumMap<>(Kind.class), released = new EnumMap<>(Kind.class);
    final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    final Map<Kind, java.util.Set<String>> releaseThreads = new EnumMap<>(Kind.class);
    public final List<FakeClient> clients = Collections.synchronizedList(new ArrayList<>());
    final AtomicInteger waits = new AtomicInteger();
    volatile String coInitThread, coUninitThread;
    final List<String> coInitThreads = Collections.synchronizedList(new ArrayList<>());

    public FakeWasapi() {
        for (Kind k : Kind.values()) {
            acquired.put(k, new AtomicInteger());
            released.put(k, new AtomicInteger());
            releaseThreads.put(k, Collections.synchronizedSet(new java.util.HashSet<>()));
        }
    }

    static MixFormat mix(int rate, int ch) {
        return MixFormat.parse(WaveFormatExtensible.encode(WasapiFormat.of(WasapiFormat.Kind.FLOAT32, rate, ch)));
    }

    public void fail(String point, int hr) { failHr.put(point, hr); }

    void failTimes(String point, int hr, int times) { failHr.put(point, hr); failTimes.put(point, times); }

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

    int live(Kind k) { return acquired.get(k).get() - released.get(k).get(); }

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
        if (changedModeOnce) { changedModeOnce = false; return RPC_E_CHANGED_MODE; }
        int hr = coInitHr;
        if (hr >= 0) { acq(Kind.COM); coInitThread = Thread.currentThread().getName(); }
        return hr;
    }

    @Override public void coUninitialize() { rel(Kind.COM); coUninitThread = Thread.currentThread().getName(); }

    @Override public long createEvent() {
        if (check("createEvent") < 0) return 0;
        acq(Kind.EVENT);
        return 1000 + acquired.get(Kind.EVENT).get();
    }

    @Override public void closeHandle(long handle) { if (handle != 0) { rel(Kind.EVENT); calls.add("CloseHandle"); } }

    @Override public int waitForSingleObject(long handle, int timeoutMs) {
        waits.incrementAndGet();
        switch (waitMode) {
            case 1:
                return WAIT_TIMEOUT;
            case 2:
                try { unblock.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return WAIT_OBJECT_0;
            default:
                try { Thread.sleep(1); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return WAIT_OBJECT_0;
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
        int hr = check("createEnumerator");
        if (hr < 0) return ComResult.fail(hr);
        acq(Kind.ENUMERATOR);
        return ComResult.of(S_OK, new FakeEnumerator());
    }

    @Override public String hotBindingFailure() { return null; }

    final class FakeEnumerator implements Enumerator {
        boolean rel;
        @Override public ComResult<List<MMDeviceEnumerator.DeviceInfo>> enumerate(int flow) {
            int hr = check("enumerate:" + side(flow));
            if (hr < 0) return ComResult.fail(hr);
            return ComResult.of(S_OK, List.copyOf(flow == E_CAPTURE ? captureDevices : renderDevices));
        }
        @Override public ComResult<Device> defaultDevice(int flow) {
            int hr = check("device:" + side(flow));
            if (hr < 0) return ComResult.fail(hr);
            acq(Kind.DEVICE);
            return ComResult.of(S_OK, new FakeDevice(flow, flow == E_CAPTURE ? "cap-0" : "ren-0"));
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
            FakeClient c = new FakeClient(flow);
            clients.add(c);
            return ComResult.of(S_OK, c);
        }
        @Override public void release() { if (!rel) { rel = true; rel(Kind.DEVICE); } }
    }

    public final class FakeClient implements Client {
        final int flow;
        boolean rel, started, initialized;
        String initMode;
        long bufferHns, periodHns;
        int sharedLowFrames, flags, bufferFrames;
        byte[] format;
        long event;
        FakeClient(int flow) { this.flow = flow; }
        String side() { return FakeWasapi.side(flow); }
        MixFormat mixF() { return flow == E_CAPTURE ? captureMix : renderMix; }

        @Override public boolean hasClient3() { return client3; }
        @Override public int isFormatSupportedExclusive(byte[] f) {
            MixFormat m = MixFormat.parse(f);
            WasapiFormat.Format ff = m.toFormat().orElse(null);
            return ff != null && exclusiveKinds.contains(ff.kind()) && ff.rate() == 48000 ? S_OK : AUDCLNT_E_UNSUPPORTED_FORMAT;
        }
        @Override public ComResult<MixFormat> mixFormat() {
            int hr = check("mixFormat:" + side());
            return hr < 0 ? ComResult.fail(hr) : ComResult.of(S_OK, mixF());
        }
        @Override public ComResult<AudioClient.DevicePeriod> devicePeriod() {
            int hr = check("devicePeriod:" + side());
            return hr < 0 ? ComResult.fail(hr) : ComResult.of(S_OK, new AudioClient.DevicePeriod(defaultPeriodHns, minPeriodHns));
        }
        @Override public ComResult<AudioClient.EnginePeriod> sharedModeEnginePeriod(byte[] f) {
            if (!client3) return ComResult.fail(E_NOINTERFACE);
            int hr = check("enginePeriod:" + side());
            return hr < 0 ? ComResult.fail(hr) : ComResult.of(S_OK, engine);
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
            int rate = MixFormat.parse(f).rate();
            bufferFrames = mode.equals("exclusive") ? (int) Math.round(perHns * rate / 1e7) : (int) Math.round(defaultPeriodHns * rate / 1e7) * 2;
            return S_OK;
        }
        @Override public int initializeSharedAudioStream(int streamFlags, int periodFrames, byte[] f) {
            calls.add("InitializeShared:" + side() + ":" + periodFrames);
            if (!client3) return E_NOINTERFACE;
            int hr = check("initialize:" + side() + ":shared-low");
            if (hr < 0) return hr;
            initialized = true;
            initMode = "shared-low";
            sharedLowFrames = periodFrames;
            flags = streamFlags;
            format = f.clone();
            bufferFrames = periodFrames * 2;
            return S_OK;
        }
        @Override public ComResult<Integer> bufferSize() {
            int hr = check("bufferSize:" + side());
            return hr < 0 ? ComResult.fail(hr) : ComResult.of(S_OK, bufferFrames);
        }
        @Override public ComResult<Long> streamLatency() { return ComResult.of(S_OK, 10000L); }
        @Override public int setEventHandle(long h) {
            int hr = check("setEvent:" + side());
            if (hr < 0) return hr;
            event = h;
            return S_OK;
        }
        @Override public int start() {
            calls.add("Start:" + side());
            int hr = check("start:" + side());
            if (hr < 0) return hr;
            started = true;
            return S_OK;
        }
        @Override public int stop() { calls.add("Stop:" + side()); started = false; return S_OK; }
        @Override public int reset() { calls.add("Reset:" + side()); return S_OK; }
        @Override public int currentPadding() { return renderHr; }
        @Override public int paddingFrames() { return bufferFrames / 2; }
        @Override public ComResult<Capture> captureClient(int maxFrames) {
            int hr = check("getService:capture");
            if (hr < 0) return ComResult.fail(hr);
            acq(Kind.CAPTURE);
            return ComResult.of(S_OK, new FakeCapture(this));
        }
        @Override public ComResult<Render> renderClient(int maxFrames) {
            int hr = check("getService:render");
            if (hr < 0) return ComResult.fail(hr);
            acq(Kind.RENDER);
            return ComResult.of(S_OK, new FakeRender());
        }
        @Override public boolean isDirect() { return true; }
        @Override public void release() {
            if (rel) return;
            rel = true;
            calls.add("Release:client:" + side());
            rel(Kind.CLIENT);
        }
    }

    private final java.util.Set<Object> alignedSeen = Collections.synchronizedSet(new java.util.HashSet<>());
    private int alignedFailures;

    /** 第一次独占 Initialize（每一侧各一次）返回未对齐，之后的（重新激活的客户端）成功。 */
    private synchronized boolean alignedUsed(FakeClient c) {
        String key = c.side();
        if (alignedSeen.contains(key)) return true;
        alignedSeen.add(key);
        alignedFailures++;
        return false;
    }

    final class FakeCapture implements Capture {
        final FakeClient client;
        boolean rel, pending;
        int n;
        FakeCapture(FakeClient c) { client = c; }
        /** 每次唤醒：第一次问有一个包，第二次问没有。 */
        @Override public int getNextPacketSize() { pending = (n++ & 1) == 0; return captureHr; }
        @Override public int nextPacketFrames() { return pending ? 48 : 0; }
        @Override public int getBuffer() { return captureHr; }
        @Override public int frames() { return 48; }
        @Override public int flags() { return AUDCLNT_BUFFERFLAGS_SILENT; }
        @Override public void copy(byte[] dst, int bytes) {}
        @Override public int releaseBuffer(int frames) { return S_OK; }
        @Override public boolean isDirect() { return true; }
        @Override public void release() { if (!rel) { rel = true; calls.add("Release:capture"); rel(Kind.CAPTURE); } }
    }

    final class FakeRender implements Render {
        boolean rel;
        int prefilled;
        @Override public int getBuffer(int frames) { return renderHr; }
        @Override public void write(byte[] src, int bytes) {}
        @Override public int releaseBuffer(int frames, int flags) {
            if (flags == AUDCLNT_BUFFERFLAGS_SILENT) { prefilled += frames; calls.add("Prefill:" + frames); }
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

    FakeClient lastClient(String side) {
        FakeClient last = null;
        synchronized (clients) {
            for (FakeClient c : clients) if (c.side().equals(side)) last = c;
        }
        return last;
    }
}
