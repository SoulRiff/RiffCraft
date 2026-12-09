package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;

import java.lang.ref.Reference;

import static dev.riffcraft.audio.io.wasapi.WasapiVtable.IAudioClient.*;
import static dev.riffcraft.audio.io.wasapi.WasapiVtable.IAudioClient3.*;

/**
 * IAudioClient（+ 可选 IAudioClient3，经 QueryInterface 获得；系统不支持时 {@link #hasClient3()} 为 false，
 * IAudioClient3 方法返回 E_NOINTERFACE）。除 {@link #getCurrentPadding} 外都是冷路径。
 *
 * <p><b>释放顺序</b>：{@link #release()} 不能与音频线程竞争。先让音频线程退出并 join，
 * 再 {@link #stop()}，再 Release 捕获/渲染客户端，最后 Release 本对象。
 */
public final class AudioClient {
    static final class Direct {
        private Direct() {}
        static native int clientGetCurrentPadding(long self, long pNumPaddingFrames);
    }

    static final HotBinding BINDING = new HotBinding(Direct.class,
            new String[]{"clientGetCurrentPadding"}, new int[]{GET_CURRENT_PADDING});

    public record DevicePeriod(long defaultHns, long minHns) {}

    public record EnginePeriod(int defaultFrames, int fundamentalFrames, int minFrames, int maxFrames) {}

    public record CurrentEnginePeriod(MixFormat format, int periodFrames) {}

    private final ComObject client;
    private final ComObject client3; // 可为 null
    private final Memory padding = new Memory(4);
    private final long paddingAddr;
    private long self;
    private final boolean direct;
    private final Function fPadding;
    private final Object[] aPadding;

    AudioClient(Pointer client, Pointer client3OrNull) {
        this.client = new ComObject(client);
        this.client3 = client3OrNull == null ? null : new ComObject(client3OrNull);
        padding.clear(4);
        paddingAddr = Pointer.nativeValue(padding);
        self = Pointer.nativeValue(client);
        direct = BINDING.bindOrMatch(this.client);
        fPadding = this.client.function(GET_CURRENT_PADDING);
        aPadding = new Object[]{client, padding};
    }

    /**
     * IMMDevice::Activate(IID_IAudioClient) → IAudioClient；useClient3 时再 QueryInterface(IID_IAudioClient3)，
     * 失败（Windows 10 1607 之前等）则无 IAudioClient3，不算错误。
     */
    public static ComResult<AudioClient> activate(MMDevice device, boolean useClient3) {
        ComResult<Pointer> r = device.activate(WasapiNative.Guids.IID_IAUDIO_CLIENT);
        if (!r.ok()) return ComResult.fail(r.hr());
        Pointer c3 = null;
        if (useClient3) {
            ComObject tmp = new ComObject(r.value());
            ComResult<Pointer> q = tmp.queryInterface(WasapiNative.Guids.IID_IAUDIO_CLIENT3);
            if (q.ok()) c3 = q.value();
        }
        try {
            return ComResult.of(r.hr(), new AudioClient(r.value(), c3));
        } catch (RuntimeException e) { // 空槽等：不泄漏引用
            new ComObject(r.value()).release();
            if (c3 != null) new ComObject(c3).release();
            throw e;
        }
    }

    public boolean hasClient3() { return client3 != null && !client3.released(); }

    public boolean isDirect() { return direct; }

    /** IAudioClient::Initialize — vtable 3。AudioSessionGuid 传 NULL。 */
    public int initialize(int shareMode, int streamFlags, long bufferHns, long periodHns, WaveFormatExtensible format) {
        format.write();
        return client.invoke(INITIALIZE, shareMode, streamFlags, bufferHns, periodHns, format.getPointer(), null);
    }

    /** IAudioClient::GetBufferSize — vtable 4（帧数）。 */
    public ComResult<Integer> getBufferSize() {
        Memory m = new Memory(4);
        m.setInt(0, 0);
        int hr = client.invoke(GET_BUFFER_SIZE, m);
        return ComResult.of(hr, m.getInt(0));
    }

    /** IAudioClient::GetStreamLatency — vtable 5（100 ns）。 */
    public ComResult<Long> getStreamLatency() {
        Memory m = ComObject.outSlot();
        int hr = client.invoke(GET_STREAM_LATENCY, m);
        return ComResult.of(hr, m.getLong(0));
    }

    /** IAudioClient::GetCurrentPadding — vtable 6。音频线程可调，不分配；之后读 {@link #paddingFrames}。 */
    public int getCurrentPadding() {
        if (self == 0) return WasapiIds.E_POINTER;
        int hr = direct ? Direct.clientGetCurrentPadding(self, paddingAddr) : fPadding.invokeInt(aPadding);
        Reference.reachabilityFence(this); // padding 内存在调用期间必须存活
        return hr;
    }

    public int paddingFrames() { return padding.getInt(0); }

    long outBaseForTest() { return paddingAddr; }

    /**
     * IAudioClient::IsFormatSupported — vtable 7。共享模式下 S_FALSE 时 value 是最接近的格式（已释放原生内存）；
     * 独占模式 ppClosestMatch 必须传 NULL，value 恒为 null —— 用 {@link ComResult#hr()} 判断，不要用 ok()。
     */
    public ComResult<MixFormat> isFormatSupported(int shareMode, WaveFormatExtensible format) {
        format.write();
        if (shareMode == WasapiIds.AUDCLNT_SHAREMODE_EXCLUSIVE) {
            return new ComResult<>(client.invoke(IS_FORMAT_SUPPORTED, shareMode, format.getPointer(), null), null);
        }
        Memory closest = ComObject.outSlot();
        int hr = client.invoke(IS_FORMAT_SUPPORTED, shareMode, format.getPointer(), closest);
        ComResult<MixFormat> c = WasapiNative.readMixFormatAndFree(ComObject.outPointer(closest));
        if (c.hr() < 0) return new ComResult<>(hr < 0 ? hr : c.hr(), null); // 最接近格式解析不了 → 当作不支持
        return new ComResult<>(hr, c.value());
    }

    /** IAudioClient::GetMixFormat — vtable 8。解析后 CoTaskMemFree。 */
    public ComResult<MixFormat> getMixFormat() {
        Memory m = ComObject.outSlot();
        int hr = client.invoke(GET_MIX_FORMAT, m);
        ComResult<MixFormat> f = WasapiNative.readMixFormatAndFree(ComObject.outPointer(m));
        if (hr < 0) return ComResult.fail(hr);
        return f.hr() < 0 ? ComResult.fail(f.hr()) : ComResult.of(hr, f.value());
    }

    /** IAudioClient::GetDevicePeriod — vtable 9。 */
    public ComResult<DevicePeriod> getDevicePeriod() {
        Memory m = new Memory(16);
        m.clear(16);
        int hr = client.invoke(GET_DEVICE_PERIOD, m.share(0, 8), m.share(8, 8));
        return ComResult.of(hr, new DevicePeriod(m.getLong(0), m.getLong(8)));
    }

    /** IAudioClient::Start — vtable 10。 */
    public int start() { return client.invoke(START); }

    /** IAudioClient::Stop — vtable 11。 */
    public int stop() { return client.invoke(STOP); }

    /** IAudioClient::Reset — vtable 12。 */
    public int reset() { return client.invoke(RESET); }

    /** IAudioClient::SetEventHandle — vtable 13。 */
    public int setEventHandle(long eventHandle) { return client.invoke(SET_EVENT_HANDLE, new Pointer(eventHandle)); }

    /** IAudioClient::GetService(IID_IAudioCaptureClient) — vtable 14。maxFrames = GetBufferSize 的帧数。 */
    public ComResult<AudioCaptureClient> getCaptureClient(int maxFrames) {
        ComResult<Pointer> r = getService(WasapiNative.Guids.IID_IAUDIO_CAPTURE_CLIENT);
        if (!r.ok()) return ComResult.fail(r.hr());
        try {
            return ComResult.of(r.hr(), new AudioCaptureClient(r.value(), maxFrames));
        } catch (RuntimeException e) {
            new ComObject(r.value()).release();
            throw e;
        }
    }

    /** IAudioClient::GetService(IID_IAudioRenderClient) — vtable 14。 */
    public ComResult<AudioRenderClient> getRenderClient(int maxFrames) {
        ComResult<Pointer> r = getService(WasapiNative.Guids.IID_IAUDIO_RENDER_CLIENT);
        if (!r.ok()) return ComResult.fail(r.hr());
        try {
            return ComResult.of(r.hr(), new AudioRenderClient(r.value(), maxFrames));
        } catch (RuntimeException e) {
            new ComObject(r.value()).release();
            throw e;
        }
    }

    private ComResult<Pointer> getService(Pointer iid) {
        Memory m = ComObject.outSlot();
        int hr = client.invoke(GET_SERVICE, iid, m);
        Pointer p = ComObject.outPointer(m);
        return hr >= 0 && p != null ? ComResult.of(hr, p) : ComResult.fail(hr >= 0 ? WasapiIds.E_POINTER : hr);
    }

    // ---- IAudioClient3 ----

    /** IAudioClient3::GetSharedModeEnginePeriod — vtable 18。format 一般是混音格式。 */
    public ComResult<EnginePeriod> getSharedModeEnginePeriod(WaveFormatExtensible format) {
        if (!hasClient3()) return ComResult.fail(WasapiIds.E_NOINTERFACE);
        format.write();
        Memory m = new Memory(16);
        m.clear(16);
        int hr = client3.invoke(GET_SHARED_MODE_ENGINE_PERIOD, format.getPointer(), m.share(0, 4), m.share(4, 4), m.share(8, 4), m.share(12, 4));
        return ComResult.of(hr, new EnginePeriod(m.getInt(0), m.getInt(4), m.getInt(8), m.getInt(12)));
    }

    /** IAudioClient3::GetCurrentSharedModeEnginePeriod — vtable 19。返回的格式已 CoTaskMemFree。 */
    public ComResult<CurrentEnginePeriod> getCurrentSharedModeEnginePeriod() {
        if (!hasClient3()) return ComResult.fail(WasapiIds.E_NOINTERFACE);
        Memory m = new Memory(16);
        m.clear(16);
        int hr = client3.invoke(GET_CURRENT_SHARED_MODE_ENGINE_PERIOD, m.share(0, 8), m.share(8, 4));
        ComResult<MixFormat> f = WasapiNative.readMixFormatAndFree(m.getPointer(0));
        if (hr < 0) return ComResult.fail(hr);
        if (f.hr() < 0) return ComResult.fail(f.hr());
        return ComResult.of(hr, new CurrentEnginePeriod(f.value(), m.getInt(8)));
    }

    /** IAudioClient3::InitializeSharedAudioStream — vtable 20。AudioSessionGuid 传 NULL。 */
    public int initializeSharedAudioStream(int streamFlags, int periodFrames, WaveFormatExtensible format) {
        if (!hasClient3()) return WasapiIds.E_NOINTERFACE;
        format.write();
        return client3.invoke(INITIALIZE_SHARED_AUDIO_STREAM, streamFlags, periodFrames, format.getPointer(), null);
    }

    /** Release IAudioClient3（若有）与 IAudioClient。幂等。调用前应已 Stop。 */
    public void release() {
        self = 0;
        if (client3 != null) client3.release();
        client.release();
    }
}
