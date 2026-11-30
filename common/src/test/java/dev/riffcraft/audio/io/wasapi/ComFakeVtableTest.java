package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 用"假 COM 对象"验证绑定层：内存里造一个 {vtbl*}，vtable 槽填 libc 里无参函数的地址
 * （getpid/getppid/getuid/getgid/sched_yield；多传的参数在 SysV/AArch64 调用约定下无害）。
 * 只调 libc，不加载任何 Windows 库。验证：① 每个包装方法调的是哪个槽；② 空槽抛异常而不是崩；
 * ③ 热路径（直接映射 / 回退路径）每次调用分配多少字节。
 */
@EnabledOnOs({OS.MAC, OS.LINUX})
class ComFakeVtableTest {
    private static final NativeLibrary C = NativeLibrary.getInstance(Platform.C_LIBRARY_NAME);
    private static long fn(String name) { return Pointer.nativeValue(C.getFunction(name)); }
    private static int call(String name) { return C.getFunction(name).invokeInt(new Object[0]); }

    /** 假对象：返回对象指针；slots[i] = 0 表示空槽。vtable/对象内存挂在 keep 上防 GC。 */
    private final java.util.List<Memory> keep = new java.util.ArrayList<>();
    private Pointer fake(long... slots) {
        Memory vtbl = new Memory(8L * slots.length);
        for (int i = 0; i < slots.length; i++) vtbl.setLong(8L * i, slots[i]);
        Memory obj = new Memory(8);
        obj.setPointer(0, vtbl);
        keep.add(vtbl);
        keep.add(obj);
        return obj;
    }

    @AfterEach void unbind() {
        AudioCaptureClient.BINDING.unbindForTest();
        AudioRenderClient.BINDING.unbindForTest();
        AudioClient.BINDING.unbindForTest();
    }

    @Test void captureClientCallsSlots345AndReleaseSlot2() {
        int pid = call("getpid"), ppid = call("getppid"), uid = call("getuid"), gid = call("getgid");
        assumeTrue(java.util.Set.of(pid, ppid, uid, gid).size() == 4);
        Pointer p = fake(0, 0, fn("getgid"), fn("getpid"), fn("getppid"), fn("getuid"));
        AudioCaptureClient c = new AudioCaptureClient(p, 2048);
        assertTrue(c.isDirect());
        assertEquals(pid, c.getBuffer());             // IAudioCaptureClient::GetBuffer — 3
        assertEquals(ppid, c.releaseBuffer(480));     // ::ReleaseBuffer — 4
        assertEquals(uid, c.getNextPacketSize());     // ::GetNextPacketSize — 5
        assertEquals(gid, c.release());               // IUnknown::Release — 2
        assertEquals(0, c.release());                 // 幂等：不再调用
        assertEquals(WasapiIds.E_POINTER, c.getBuffer()); // 释放后热调用不碰原生
    }

    @Test void fallbackPathWhenVtableDiffersFromBoundOne() {
        int pid = call("getpid"), ppid = call("getppid"), uid = call("getuid");
        assumeTrue(java.util.Set.of(pid, ppid, uid).size() == 3);
        AudioCaptureClient first = new AudioCaptureClient(fake(0, 0, 0, fn("sched_yield"), fn("sched_yield"), fn("sched_yield")), 64);
        assertTrue(first.isDirect());
        AudioCaptureClient second = new AudioCaptureClient(fake(0, 0, 0, fn("getpid"), fn("getppid"), fn("getuid")), 64);
        assertFalse(second.isDirect());               // 槽地址与已绑定的不同 → 回退到 Function.invoke
        assertEquals(pid, second.getBuffer());
        assertEquals(ppid, second.releaseBuffer(1000)); // 超出盒子缓存
        assertEquals(uid, second.getNextPacketSize());
        assertEquals(0, first.getBuffer());
    }

    @Test void renderClientCallsSlots34() {
        int pid = call("getpid"), ppid = call("getppid");
        AudioRenderClient r = new AudioRenderClient(fake(0, 0, 0, fn("getpid"), fn("getppid")), 1024);
        assertTrue(r.isDirect());
        assertEquals(pid, r.getBuffer(256));          // IAudioRenderClient::GetBuffer — 3
        assertEquals(ppid, r.releaseBuffer(256, 0));  // ::ReleaseBuffer — 4
    }

    @Test void audioClientSlots() {
        int pid = call("getpid"), ppid = call("getppid"), uid = call("getuid");
        assumeTrue(java.util.Set.of(pid, ppid, uid).size() == 3);
        long[] s = new long[15];
        s[6] = fn("getpid");      // GetCurrentPadding
        s[10] = fn("getppid");    // Start
        s[11] = fn("getuid");     // Stop
        AudioClient a = new AudioClient(fake(s), null);
        assertEquals(pid, a.getCurrentPadding());
        assertEquals(ppid, a.start());
        assertEquals(uid, a.stop());
        assertFalse(a.hasClient3());
        assertEquals(WasapiIds.E_NOINTERFACE, a.getSharedModeEnginePeriod(null).hr());
        assertEquals(WasapiIds.E_NOINTERFACE, a.initializeSharedAudioStream(0, 480, null));
    }

    @Test void nullSlotThrowsInsteadOfCrashing() {
        assertThrows(IllegalStateException.class, () -> new AudioCaptureClient(fake(0, 0, 0, fn("getpid"), 0, fn("getpid")), 64));
        assertThrows(IllegalArgumentException.class, () -> new ComObject(Pointer.NULL));
        Memory nullVtbl = new Memory(8);
        nullVtbl.setLong(0, 0);
        assertThrows(IllegalStateException.class, () -> new ComObject(nullVtbl));
    }

    // ---- 分配测量 ----

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    private interface Body { void run(); }

    private static double bytesPerCall(Body body, int calls) {
        for (int i = 0; i < 50_000; i++) body.run(); // 预热到 C2
        long a0 = allocated();
        long a1 = allocated(); // 校准 getCurrentThreadAllocatedBytes 自身
        for (int i = 0; i < calls; i++) body.run();
        long a2 = allocated();
        return (a2 - a1 - (a1 - a0)) / (double) calls;
    }

    @Test void hotCallsAllocateNothingOnDirectPath() {
        long y = fn("sched_yield");
        AudioCaptureClient c = new AudioCaptureClient(fake(0, 0, 0, y, y, y), 4096);
        AudioRenderClient r = new AudioRenderClient(fake(0, 0, 0, y, y), 4096);
        long[] s = new long[15];
        s[6] = y;
        AudioClient a = new AudioClient(fake(s), null);
        assertTrue(c.isDirect() && r.isDirect() && a.isDirect());
        int n = 200_000;
        int[] sink = new int[1];
        double perPeriod = bytesPerCall(() -> {
            sink[0] += c.getNextPacketSize() + c.nextPacketFrames();
            sink[0] += c.getBuffer() + c.frames() + c.flags() + (int) c.dataAddress();
            sink[0] += c.releaseBuffer(480);
            sink[0] += a.getCurrentPadding() + a.paddingFrames();
            sink[0] += r.getBuffer(480) + (int) r.dataAddress();
            sink[0] += r.releaseBuffer(480, WasapiIds.AUDCLNT_BUFFERFLAGS_SILENT);
        }, n);
        System.out.printf("[alloc] direct path: %.3f bytes per period (6 COM calls)%n", perPeriod);
        assertTrue(perPeriod < 0.5, "direct path allocates " + perPeriod + " B/period");
    }

    @Test void fallbackPathAllocationIsMeasuredAndBounded() {
        long y = fn("sched_yield");
        new AudioCaptureClient(fake(0, 0, 0, fn("getpid"), fn("getpid"), fn("getpid")), 16); // 先占住绑定
        AudioCaptureClient c = new AudioCaptureClient(fake(0, 0, 0, y, y, y), 4096);
        assertFalse(c.isDirect());
        double per = bytesPerCall(() -> { c.getNextPacketSize(); c.getBuffer(); c.releaseBuffer(480); }, 100_000) / 3;
        System.out.printf("[alloc] fallback Function.invoke path: %.1f bytes per call%n", per);
        assertTrue(per < 128, "fallback allocates " + per + " B/call");
    }

    @Test void nativeAddressCopiesWithoutAllocating() {
        Memory buf = new Memory(4096);
        byte[] heap = new byte[4096];
        for (int i = 0; i < heap.length; i++) heap[i] = (byte) i;
        NativeAddress na = new NativeAddress();
        long addr = Pointer.nativeValue(buf);
        double per = bytesPerCall(() -> { na.set(addr).write(0, heap, 0, 3840); na.read(0, heap, 0, 3840); }, 100_000);
        System.out.printf("[alloc] NativeAddress copy: %.3f bytes per period%n", per);
        assertTrue(per < 0.5);
        assertEquals((byte) 200, buf.getByte(200));
    }
}
