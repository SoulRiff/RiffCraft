package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Callback;
import com.sun.jna.CallbackReference;
import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 假 vtable 槽里放 JNA Callback（libffi 闭包），记录收到的每个参数：验证 this、帧数/标志、64 位 REFERENCE_TIME、
 * NULL 参数、out 指针落在包装对象自己的 out 内存里、回调经 out 指针写回的值被包装对象正确读出。
 * 直接映射路径与 Function 回退路径各测一遍。只用本机 libffi，不加载任何 Windows 库。
 */
@EnabledOnOs({OS.MAC, OS.LINUX})
class ComArgsCallbackTest {
    // ---- 每种签名一个回调接口（指针一律按 long 接收，便于比较地址） ----
    public interface P1 extends Callback { int invoke(long self, long p); }
    public interface P2 extends Callback { int invoke(long self, long a, long b); }
    public interface I1 extends Callback { int invoke(long self, int n); }
    public interface IP extends Callback { int invoke(long self, int n, long p); }
    public interface II extends Callback { int invoke(long self, int n, int flags); }
    public interface P5 extends Callback { int invoke(long self, long a, long b, long c, long d, long e); }
    public interface Init extends Callback { int invoke(long self, int share, int flags, long buf, long period, long fmt, long guid); }
    public interface IsFmt extends Callback { int invoke(long self, int share, long fmt, long closest); }
    public interface InitShared extends Callback { int invoke(long self, int flags, int period, long fmt, long guid); }
    public interface Activate extends Callback { int invoke(long self, long iid, int ctx, long params, long ppv); }

    /** 每次回调记录的参数（boxed，回调线程就是测试线程）。 */
    private final List<Object[]> calls = new ArrayList<>();
    private final List<Object> keep = new ArrayList<>();

    /** 回调里写 out 指针前先判 NULL：NULL 记一次失败而不是让 JVM 崩在 native 回调里。 */
    private final List<String> failures = new ArrayList<>();

    private void setL(long p, long v) {
        if (p == 0) { failures.add("NULL out pointer (long write)"); return; }
        new Pointer(p).setLong(0, v);
    }

    private void setI(long p, int v) {
        if (p == 0) { failures.add("NULL out pointer (int write)"); return; }
        new Pointer(p).setInt(0, v);
    }

    private Object[] last() { return calls.get(calls.size() - 1); }

    private long fp(Callback cb) {
        keep.add(cb);
        return Pointer.nativeValue(CallbackReference.getFunctionPointer(cb));
    }

    private Pointer fake(long... slots) {
        Memory vtbl = new Memory(8L * slots.length);
        for (int i = 0; i < slots.length; i++) vtbl.setLong(8L * i, slots[i]);
        Memory obj = new Memory(8);
        obj.setPointer(0, vtbl);
        keep.add(vtbl);
        keep.add(obj);
        return obj;
    }

    private static long self(Pointer p) { return Pointer.nativeValue(p); }

    @AfterEach void unbind() {
        try {
            assertTrue(failures.isEmpty(), "callbacks received NULL out pointers: " + failures);
        } finally {
            AudioCaptureClient.BINDING.unbindForTest();
            AudioRenderClient.BINDING.unbindForTest();
            AudioClient.BINDING.unbindForTest();
        }
    }

    // ---- IAudioCaptureClient ----

    private Pointer captureFake() {
        P5 get = (s, ppData, pFrames, pFlags, pDev, pQpc) -> {
            calls.add(new Object[]{"get", s, ppData, pFrames, pFlags, pDev, pQpc});
            setL(ppData, 0x1122334455667788L);
            setI(pFrames, 441);
            setI(pFlags, WasapiIds.AUDCLNT_BUFFERFLAGS_SILENT);
            setL(pDev, 0x0102030405060708L);
            setL(pQpc, 0x7FEDCBA987654321L);
            return 0;
        };
        I1 rel = (s, n) -> { calls.add(new Object[]{"rel", s, n}); return 0; };
        P1 next = (s, p) -> { calls.add(new Object[]{"next", s, p}); setI(p, 512); return 0; };
        return fake(0, 0, 0, fp(get), fp(rel), fp(next));
    }

    private void checkCapture(AudioCaptureClient c, Pointer p) {
        long out = c.outBaseForTest();
        assertEquals(0, c.getBuffer());
        Object[] a = last();
        assertEquals("get", a[0]);
        assertEquals(self(p), (long) a[1]);
        // 精确偏移：data / frames / flags / devicePos / qpc（见 AudioCaptureClient 的 out 布局）
        long[] expect = {0, 8, 12, 16, 24};
        for (int i = 0; i < expect.length; i++) assertEquals(out + expect[i], (long) a[i + 2], "out arg " + (i + 2));
        assertEquals(0x1122334455667788L, c.dataAddress());
        assertEquals(441, c.frames());
        assertEquals(WasapiIds.AUDCLNT_BUFFERFLAGS_SILENT, c.flags());
        assertEquals(0x0102030405060708L, c.devicePosition());
        assertEquals(0x7FEDCBA987654321L, c.qpcPosition());

        assertEquals(0, c.releaseBuffer(441));
        assertArrayEquals(new Object[]{"rel", self(p), 441}, last());
        assertEquals(0, c.releaseBuffer(70000)); // 超出盒子缓存
        assertArrayEquals(new Object[]{"rel", self(p), 70000}, last());

        assertEquals(0, c.getNextPacketSize());
        assertEquals(self(p), (long) last()[1]);
        long np = (long) last()[2];
        assertEquals(out + 32, np, "nextPacketSize out offset");
        assertEquals(512, c.nextPacketFrames());
    }

    @Test void captureArgsDirectPath() {
        Pointer p = captureFake();
        AudioCaptureClient c = new AudioCaptureClient(p, 2048);
        assertTrue(c.isDirect());
        checkCapture(c, p);
    }

    @Test void captureArgsFallbackPath() {
        new AudioCaptureClient(captureFake(), 16); // 先用另一组闭包地址占住绑定
        Pointer p = captureFake();
        AudioCaptureClient c = new AudioCaptureClient(p, 2048);
        assertFalse(c.isDirect());
        checkCapture(c, p);
    }

    // ---- IAudioRenderClient ----

    private Pointer renderFake() {
        IP get = (s, n, pp) -> { calls.add(new Object[]{"get", s, n, pp}); setL(pp, 0xCAFEBABE00L); return 0; };
        II rel = (s, n, f) -> { calls.add(new Object[]{"rel", s, n, f}); return 0; };
        return fake(0, 0, 0, fp(get), fp(rel));
    }

    private void checkRender(AudioRenderClient r, Pointer p) {
        assertEquals(0, r.getBuffer(480));
        Object[] a = last();
        assertEquals(self(p), (long) a[1]);
        assertEquals(480, a[2]);
        assertEquals(r.outBaseForTest(), (long) a[3]);
        assertEquals(0xCAFEBABE00L, r.dataAddress());
        assertEquals(0, r.releaseBuffer(480, 0));
        assertArrayEquals(new Object[]{"rel", self(p), 480, 0}, last());
        assertEquals(0, r.releaseBuffer(96, WasapiIds.AUDCLNT_BUFFERFLAGS_SILENT));
        assertArrayEquals(new Object[]{"rel", self(p), 96, 2}, last());
        assertEquals(0, r.releaseBuffer(5000, 0x7));
        assertArrayEquals(new Object[]{"rel", self(p), 5000, 7}, last());
    }

    @Test void renderArgsDirectPath() {
        Pointer p = renderFake();
        AudioRenderClient r = new AudioRenderClient(p, 1024);
        assertTrue(r.isDirect());
        checkRender(r, p);
    }

    @Test void renderArgsFallbackPath() {
        new AudioRenderClient(renderFake(), 16);
        Pointer p = renderFake();
        AudioRenderClient r = new AudioRenderClient(p, 1024);
        assertFalse(r.isDirect());
        checkRender(r, p);
    }

    // ---- IAudioClient / IAudioClient3 ----

    private Pointer clientFake() {
        long[] s = new long[15];
        s[3] = fp((Init) (self, share, flags, buf, period, fmt, guid) -> {
            calls.add(new Object[]{"init", self, share, flags, buf, period, fmt, guid});
            return 0;
        });
        s[6] = fp((P1) (self, p) -> { calls.add(new Object[]{"pad", self, p}); setI(p, 123); return 0; });
        s[7] = fp((IsFmt) (self, share, fmt, closest) -> { calls.add(new Object[]{"isfmt", self, share, fmt, closest}); return 0; });
        s[9] = fp((P2) (self, a, b) -> {
            calls.add(new Object[]{"period", self, a, b});
            setL(a, 100000L);
            setL(b, 0x1_0000_7530L); // 高 32 位非零：验证按 64 位读回
            return 0;
        });
        return fake(s);
    }

    private Pointer client3Fake() {
        long[] s = new long[21];
        s[18] = fp((P5) (self, fmt, d, f, mn, mx) -> {
            calls.add(new Object[]{"engine", self, fmt, d, f, mn, mx});
            setI(d, 480);
            setI(f, 48);
            setI(mn, 96);
            setI(mx, 960);
            return 0;
        });
        s[20] = fp((InitShared) (self, flags, period, fmt, guid) -> {
            calls.add(new Object[]{"initShared", self, flags, period, fmt, guid});
            return 0;
        });
        return fake(s);
    }

    private void checkClient(AudioClient a, Pointer p, Pointer p3) {
        WaveFormatExtensible fmt = WaveFormatExtensible.of(WasapiFormat.of(WasapiFormat.Kind.FLOAT32, 48000, 2));
        long fmtAddr = Pointer.nativeValue(fmt.getPointer());

        // Initialize(SHARED, EVENTCALLBACK, > 2^32, 另一个不同的 long, fmt, NULL)
        long buf = 0x1_2345_6789L, period = 0x2_0000_0001L;
        assertEquals(0, a.initialize(WasapiIds.AUDCLNT_SHAREMODE_SHARED, WasapiIds.AUDCLNT_STREAMFLAGS_EVENTCALLBACK, buf, period, fmt));
        assertArrayEquals(new Object[]{"init", self(p), 0, 0x00040000, buf, period, fmtAddr, 0L}, last());

        assertEquals(0, a.getCurrentPadding());
        assertEquals(self(p), (long) last()[1]);
        assertEquals(a.outBaseForTest(), (long) last()[2]);
        assertEquals(123, a.paddingFrames());

        // 独占 IsFormatSupported：ppClosestMatch 必须是 NULL
        ComResult<MixFormat> fs = a.isFormatSupported(WasapiIds.AUDCLNT_SHAREMODE_EXCLUSIVE, fmt);
        assertEquals(0, fs.hr());
        assertNull(fs.value());
        assertArrayEquals(new Object[]{"isfmt", self(p), 1, fmtAddr, 0L}, last());

        ComResult<AudioClient.DevicePeriod> dp = a.getDevicePeriod();
        assertEquals(self(p), (long) last()[1]);
        assertNotEquals(0L, (long) last()[2]);
        assertEquals(8L, (long) last()[3] - (long) last()[2]);
        assertEquals(new AudioClient.DevicePeriod(100000L, 0x1_0000_7530L), dp.value());

        assertTrue(a.hasClient3());
        ComResult<AudioClient.EnginePeriod> ep = a.getSharedModeEnginePeriod(fmt);
        Object[] e = last();
        assertEquals("engine", e[0]);
        assertEquals(self(p3), (long) e[1]); // 走 IAudioClient3 指针，不是 IAudioClient
        assertEquals(fmtAddr, (long) e[2]);
        assertEquals(new AudioClient.EnginePeriod(480, 48, 96, 960), ep.value());

        assertEquals(0, a.initializeSharedAudioStream(WasapiIds.AUDCLNT_STREAMFLAGS_EVENTCALLBACK, 96, fmt));
        assertArrayEquals(new Object[]{"initShared", self(p3), 0x00040000, 96, fmtAddr, 0L}, last());
    }

    @Test void audioClientArgsDirectPath() {
        Pointer p = clientFake(), p3 = client3Fake();
        AudioClient a = new AudioClient(p, p3);
        assertTrue(a.isDirect());
        checkClient(a, p, p3);
    }

    @Test void audioClientArgsFallbackPath() {
        new AudioClient(clientFake(), null);
        Pointer p = clientFake(), p3 = client3Fake();
        AudioClient a = new AudioClient(p, p3);
        assertFalse(a.isDirect());
        checkClient(a, p, p3);
    }

    // ---- IMMDevice::Activate ----

    @Test void activateArgs() {
        long fakeClient = 0x00007F00DEADBEE0L;
        long[] s = new long[7];
        s[3] = fp((Activate) (self, iid, ctx, params, ppv) -> {
            calls.add(new Object[]{"activate", self, iid, ctx, params, ppv});
            setL(ppv, fakeClient);
            return 0;
        });
        Pointer p = fake(s);
        MMDevice d = new MMDevice(p);
        ComResult<Pointer> r = d.activate(WasapiNative.Guids.IID_IAUDIO_CLIENT);
        Object[] a = last();
        assertEquals(self(p), (long) a[1]);
        long iid = (long) a[2];
        assertArrayEquals(WasapiIds.guidBytes(WasapiIds.IID_IAUDIO_CLIENT), new Pointer(iid).getByteArray(0, 16));
        assertEquals(WasapiIds.CLSCTX_ALL, a[3]);
        assertEquals(0L, a[4]); // pActivationParams = NULL
        assertNotEquals(0L, (long) a[5]);
        assertTrue(r.ok());
        assertEquals(fakeClient, Pointer.nativeValue(r.value()));
    }
}
