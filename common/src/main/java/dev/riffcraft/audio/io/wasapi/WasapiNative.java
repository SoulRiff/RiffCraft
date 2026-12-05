package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.WString;

import java.lang.ref.Reference;

/**
 * ole32 / kernel32 / avrt 的最小 JNA 直接映射（{@code Native.register}）。
 *
 * <p>每个库在自己的嵌套类里，第一次调用该库的函数时才加载（类初始化）；本类自身的初始化不碰任何原生库，
 * Mac/Linux 上加载本类安全。公开方法在非 64 位 Windows 上抛 {@link UnsupportedOperationException}。
 * avrt 加载失败只表示"没有 MMCSS"，不致命。
 *
 * <p>句柄（HANDLE）一律用 long 传递：直接映射下 long 参数不分配对象，WaitForSingleObject 可在音频线程调用。
 */
public final class WasapiNative {
    private WasapiNative() {}

    public static final int INFINITE = 0xFFFFFFFF;

    /** 64 位 Windows？（只看系统属性，不加载原生库。） */
    public static boolean isSupportedPlatform() { return Platform.isWindows() && Platform.is64Bit(); }

    static void requireSupported() {
        if (!isSupportedPlatform()) throw new UnsupportedOperationException("WASAPI needs 64-bit Windows");
    }

    // ---- ole32 ----
    private static final class Ole32 {
        static { Native.register(Ole32.class, NativeLibrary.getInstance("ole32")); }
        static native int CoInitializeEx(Pointer pvReserved, int dwCoInit);
        static native void CoUninitialize();
        static native int CoCreateInstance(Pointer rclsid, Pointer pUnkOuter, int dwClsContext, Pointer riid, Pointer ppv);
        static native void CoTaskMemFree(Pointer pv);
        static native int PropVariantClear(Pointer pvar);
    }

    /** CoInitializeEx(NULL, COINIT_MULTITHREADED)。S_OK / S_FALSE（已初始化）都要配对 {@link #coUninitialize}；RPC_E_CHANGED_MODE 不要。 */
    public static int coInitializeMta() {
        requireSupported();
        return Ole32.CoInitializeEx(null, WasapiIds.COINIT_MULTITHREADED);
    }

    public static void coUninitialize() {
        requireSupported();
        Ole32.CoUninitialize();
    }

    /** CoCreateInstance(clsid, NULL, ctx, iid, &ppv)：成功时 out 写入接口指针。 */
    static int coCreateInstance(Pointer clsid, int clsCtx, Pointer iid, Memory out) {
        requireSupported();
        return Ole32.CoCreateInstance(clsid, null, clsCtx, iid, out);
    }

    public static void coTaskMemFree(Pointer p) {
        requireSupported();
        if (p != null) Ole32.CoTaskMemFree(p);
    }

    static int propVariantClear(Pointer pv) {
        requireSupported();
        return Ole32.PropVariantClear(pv);
    }

    /**
     * 解析 COM 分配的 WAVEFORMATEX* 并 CoTaskMemFree。p 为 null → (S_OK, null)；
     * 解析失败（坏 cbSize 等）→ AUDCLNT_E_UNSUPPORTED_FORMAT，不抛异常。无论如何都释放。
     */
    static ComResult<MixFormat> readMixFormatAndFree(Pointer p) {
        return readMixFormatAndFree(p, WasapiNative::coTaskMemFree);
    }

    /** 可注入释放函数（测试用；Mac 上没有 CoTaskMemFree）。 */
    static ComResult<MixFormat> readMixFormatAndFree(Pointer p, java.util.function.Consumer<Pointer> free) {
        if (p == null) return new ComResult<>(WasapiIds.S_OK, null);
        try {
            return ComResult.of(WasapiIds.S_OK, MixFormat.read(p));
        } catch (RuntimeException e) {
            return ComResult.fail(WasapiIds.AUDCLNT_E_UNSUPPORTED_FORMAT);
        } finally {
            free.accept(p);
        }
    }

    // ---- kernel32 ----
    private static final class Kernel32 {
        static { Native.register(Kernel32.class, NativeLibrary.getInstance("kernel32")); }
        static native long CreateEventW(long lpEventAttributes, int bManualReset, int bInitialState, long lpName);
        static native int WaitForSingleObject(long hHandle, int dwMilliseconds);
        static native int WaitForMultipleObjects(int nCount, long lpHandles, int bWaitAll, int dwMilliseconds);
        static native int CloseHandle(long hObject);
    }

    /** CreateEventW(NULL, FALSE, FALSE, NULL)：自动复位、初始无信号。失败返回 0。 */
    public static long createEvent() {
        requireSupported();
        return Kernel32.CreateEventW(0, 0, 0, 0);
    }

    /** 音频线程可调：直接映射 + 原始类型参数，不分配。返回 WAIT_OBJECT_0 / WAIT_TIMEOUT / WAIT_FAILED。 */
    public static int waitForSingleObject(long handle, int timeoutMs) {
        return Kernel32.WaitForSingleObject(handle, timeoutMs);
    }

    /**
     * 音频线程可调：WaitForMultipleObjects(count, handles, FALSE, timeout)。handlesAddress 指向调用者预分配的
     * HANDLE 数组（原生内存），直接映射 + 原始类型参数，不分配。返回 WAIT_OBJECT_0 + 下标 / WAIT_TIMEOUT / WAIT_FAILED。
     */
    public static int waitForAny(int count, long handlesAddress, int timeoutMs) {
        return Kernel32.WaitForMultipleObjects(count, handlesAddress, 0, timeoutMs);
    }

    public static boolean closeHandle(long handle) {
        requireSupported();
        return handle != 0 && Kernel32.CloseHandle(handle) != 0;
    }

    /** JNA 在每次原生调用后保存的 GetLastError（本线程）。CreateEvent 失败时写进原因里（{@link NativeWasapiApi#lastOsError}）。 */
    public static int getLastError() {
        requireSupported();
        return Native.getLastError();
    }

    // ---- avrt（MMCSS），延迟加载，失败不致命 ----
    private static final class Avrt {
        static final Throwable LOAD_ERROR;
        static {
            Throwable err = null;
            try {
                Native.register(Avrt.class, NativeLibrary.getInstance("avrt"));
            } catch (Throwable t) {
                err = t;
            }
            LOAD_ERROR = err;
        }
        static native long AvSetMmThreadCharacteristicsW(WString taskName, long lpTaskIndex);
        static native int AvRevertMmThreadCharacteristics(long avrtHandle);
    }

    /** avrt.dll 可用？（第一次调用时尝试加载。） */
    public static boolean mmcssAvailable() {
        if (!isSupportedPlatform()) return false;
        return Avrt.LOAD_ERROR == null;
    }

    /** 当前线程加入 MMCSS 任务（如 "Pro Audio"）。返回句柄，失败或无 avrt 返回 0。 */
    public static long mmcssEnter(String task) {
        if (!mmcssAvailable()) return 0;
        Memory taskIndex = new Memory(4);
        taskIndex.setInt(0, 0);
        try {
            return Avrt.AvSetMmThreadCharacteristicsW(new WString(task), Pointer.nativeValue(taskIndex));
        } catch (Throwable t) {
            return 0;
        } finally {
            Reference.reachabilityFence(taskIndex);
        }
    }

    public static boolean mmcssLeave(long handle) {
        if (handle == 0 || !mmcssAvailable()) return false;
        try {
            return Avrt.AvRevertMmThreadCharacteristics(handle) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- 常驻原生内存里的 GUID / PROPERTYKEY（只在 Windows 上首次用到时分配，永不释放） ----
    static final class Guids {
        static final Memory CLSID_MM_DEVICE_ENUMERATOR = mem(WasapiIds.guidBytes(WasapiIds.CLSID_MM_DEVICE_ENUMERATOR));
        static final Memory IID_IMM_DEVICE_ENUMERATOR = mem(WasapiIds.guidBytes(WasapiIds.IID_IMM_DEVICE_ENUMERATOR));
        static final Memory IID_IAUDIO_CLIENT = mem(WasapiIds.guidBytes(WasapiIds.IID_IAUDIO_CLIENT));
        static final Memory IID_IAUDIO_CLIENT3 = mem(WasapiIds.guidBytes(WasapiIds.IID_IAUDIO_CLIENT3));
        static final Memory IID_IAUDIO_CAPTURE_CLIENT = mem(WasapiIds.guidBytes(WasapiIds.IID_IAUDIO_CAPTURE_CLIENT));
        static final Memory IID_IAUDIO_RENDER_CLIENT = mem(WasapiIds.guidBytes(WasapiIds.IID_IAUDIO_RENDER_CLIENT));
        static final Memory PKEY_DEVICE_FRIENDLY_NAME = mem(WasapiIds.propertyKeyBytes(
                WasapiIds.PKEY_DEVICE_FRIENDLY_NAME_FMTID, WasapiIds.PKEY_DEVICE_FRIENDLY_NAME_PID));

        private static Memory mem(byte[] b) {
            Memory m = new Memory(b.length);
            m.write(0, b, 0, b.length);
            return m;
        }
    }
}
