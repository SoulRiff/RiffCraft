package dev.riffcraft.audio.io.wasapi;

import java.util.List;

/**
 * {@link WasapiApi} 的真实实现：包装 Task 2 的绑定类（{@link MMDeviceEnumerator}、{@link AudioClient} 等）。
 * 只在 64 位 Windows 上能用；类本身加载不碰原生库。热路径方法直接转发到不分配的绑定方法，
 * 采集/渲染数据用 {@link NativeAddress}（可重设地址的 Pointer）与预分配数组互拷，不新建 ByteBuffer。
 */
public final class NativeWasapiApi implements WasapiApi {
    @Override public int coInitializeMta() { return WasapiNative.coInitializeMta(); }

    @Override public void coUninitialize() { WasapiNative.coUninitialize(); }

    @Override public long createEvent() { return WasapiNative.createEvent(); }

    @Override public int lastOsError() { return WasapiNative.getLastError(); }

    @Override public void closeHandle(long handle) { WasapiNative.closeHandle(handle); }

    @Override public int waitForSingleObject(long handle, int timeoutMs) { return WasapiNative.waitForSingleObject(handle, timeoutMs); }

    /** 预分配的两个 HANDLE（只有音频线程用；一个后端一个 NativeWasapiApi）。 */
    private final com.sun.jna.Memory handles = new com.sun.jna.Memory(16);
    private final long handlesAddr = com.sun.jna.Pointer.nativeValue(handles);

    @Override public int waitForTwo(long h0, long h1, int timeoutMs) {
        handles.setLong(0, h0);
        handles.setLong(8, h1);
        int r = WasapiNative.waitForAny(2, handlesAddr, timeoutMs);
        java.lang.ref.Reference.reachabilityFence(handles);
        return r;
    }

    @Override public long mmcssEnter(String task) { return WasapiNative.mmcssEnter(task); }

    @Override public void mmcssLeave(long handle) { WasapiNative.mmcssLeave(handle); }

    @Override public ComResult<Enumerator> createEnumerator() {
        ComResult<MMDeviceEnumerator> r = MMDeviceEnumerator.create();
        return r.ok() ? ComResult.of(r.hr(), new NEnumerator(r.value())) : ComResult.fail(r.hr());
    }

    @Override public String hotBindingFailure() {
        StringBuilder sb = new StringBuilder();
        append(sb, "client", AudioClient.BINDING.failure());
        append(sb, "capture", AudioCaptureClient.BINDING.failure());
        append(sb, "render", AudioRenderClient.BINDING.failure());
        return sb.length() == 0 ? null : sb.toString();
    }

    private static void append(StringBuilder sb, String what, Throwable t) {
        if (t == null) return;
        if (sb.length() > 0) sb.append("; ");
        sb.append(what).append(": ").append(t);
    }

    private static final class NEnumerator implements Enumerator {
        private final MMDeviceEnumerator e;
        NEnumerator(MMDeviceEnumerator e) { this.e = e; }

        @Override public ComResult<List<MMDeviceEnumerator.DeviceInfo>> enumerate(int dataFlow) { return e.enumerate(dataFlow); }

        @Override public ComResult<Device> defaultDevice(int dataFlow) {
            return wrap(e.getDefault(dataFlow, WasapiIds.E_CONSOLE));
        }

        @Override public ComResult<Device> defaultDevice(int dataFlow, int role) {
            return wrap(e.getDefault(dataFlow, role));
        }

        @Override public ComResult<Device> device(String id) { return wrap(e.getDevice(id)); }

        private static ComResult<Device> wrap(ComResult<MMDevice> r) {
            return r.ok() ? ComResult.of(r.hr(), new NDevice(r.value())) : ComResult.fail(r.hr());
        }

        @Override public void release() { e.release(); }
    }

    private static final class NDevice implements Device {
        private final MMDevice d;
        NDevice(MMDevice d) { this.d = d; }

        @Override public String id() {
            ComResult<String> r = d.getId();
            return r.ok() ? r.value() : null;
        }

        @Override public int state() {
            ComResult<Integer> r = d.getState();
            return r.ok() ? r.value() : -1;
        }

        @Override public ComResult<Client> activate() {
            ComResult<AudioClient> r = AudioClient.activate(d, true);
            return r.ok() ? ComResult.of(r.hr(), new NClient(r.value())) : ComResult.fail(r.hr());
        }

        @Override public void release() { d.release(); }
    }

    private static final class NClient implements Client {
        private final AudioClient c;
        NClient(AudioClient c) { this.c = c; }

        @Override public boolean hasClient3() { return c.hasClient3(); }

        @Override public int isFormatSupportedExclusive(byte[] format) {
            return c.isFormatSupported(WasapiIds.AUDCLNT_SHAREMODE_EXCLUSIVE, WaveFormatExtensible.fromBytes(format)).hr();
        }

        @Override public ComResult<MixFormat> mixFormat() { return c.getMixFormat(); }

        @Override public ComResult<AudioClient.DevicePeriod> devicePeriod() { return c.getDevicePeriod(); }

        @Override public ComResult<AudioClient.EnginePeriod> sharedModeEnginePeriod(byte[] format) {
            return c.getSharedModeEnginePeriod(WaveFormatExtensible.fromBytes(format));
        }

        @Override public ComResult<Integer> currentSharedModeEnginePeriod() {
            ComResult<AudioClient.CurrentEnginePeriod> r = c.getCurrentSharedModeEnginePeriod();
            return r.ok() ? ComResult.of(r.hr(), r.value().periodFrames()) : ComResult.fail(r.hr());
        }

        @Override public int initialize(int shareMode, int streamFlags, long bufferHns, long periodHns, byte[] format) {
            return c.initialize(shareMode, streamFlags, bufferHns, periodHns, WaveFormatExtensible.fromBytes(format));
        }

        @Override public int initializeSharedAudioStream(int streamFlags, int periodFrames, byte[] format) {
            return c.initializeSharedAudioStream(streamFlags, periodFrames, WaveFormatExtensible.fromBytes(format));
        }

        @Override public ComResult<Integer> bufferSize() { return c.getBufferSize(); }

        @Override public ComResult<Long> streamLatency() { return c.getStreamLatency(); }

        @Override public int setEventHandle(long handle) { return c.setEventHandle(handle); }

        @Override public int start() { return c.start(); }

        @Override public int stop() { return c.stop(); }

        @Override public int reset() { return c.reset(); }

        @Override public int currentPadding() { return c.getCurrentPadding(); }

        @Override public int paddingFrames() { return c.paddingFrames(); }

        @Override public ComResult<Capture> captureClient(int maxFrames) {
            ComResult<AudioCaptureClient> r = c.getCaptureClient(maxFrames);
            return r.ok() ? ComResult.of(r.hr(), new NCapture(r.value())) : ComResult.fail(r.hr());
        }

        @Override public ComResult<Render> renderClient(int maxFrames) {
            ComResult<AudioRenderClient> r = c.getRenderClient(maxFrames);
            return r.ok() ? ComResult.of(r.hr(), new NRender(r.value())) : ComResult.fail(r.hr());
        }

        @Override public boolean isDirect() { return c.isDirect(); }

        @Override public void release() { c.release(); }
    }

    private static final class NCapture implements Capture {
        private final AudioCaptureClient c;
        private final NativeAddress data = new NativeAddress();
        NCapture(AudioCaptureClient c) { this.c = c; }

        @Override public int getNextPacketSize() { return c.getNextPacketSize(); }
        @Override public int nextPacketFrames() { return c.nextPacketFrames(); }
        @Override public int getBuffer() { return c.getBuffer(); }
        @Override public int frames() { return c.frames(); }
        @Override public int flags() { return c.flags(); }

        @Override public void copy(byte[] dst, int bytes) {
            long a = c.dataAddress();
            if (a == 0 || bytes <= 0) return;
            data.set(a).read(0, dst, 0, bytes);
        }

        @Override public int releaseBuffer(int frames) { return c.releaseBuffer(frames); }
        @Override public boolean isDirect() { return c.isDirect(); }
        @Override public void release() { c.release(); }
    }

    private static final class NRender implements Render {
        private final AudioRenderClient r;
        private final NativeAddress data = new NativeAddress();
        NRender(AudioRenderClient r) { this.r = r; }

        @Override public int getBuffer(int frames) { return r.getBuffer(frames); }

        @Override public void write(byte[] src, int bytes) {
            long a = r.dataAddress();
            if (a == 0 || bytes <= 0) return;
            data.set(a).write(0, src, 0, bytes);
        }

        @Override public int releaseBuffer(int frames, int flags) { return r.releaseBuffer(frames, flags); }
        @Override public boolean isDirect() { return r.isDirect(); }
        @Override public void release() { r.release(); }
    }
}
