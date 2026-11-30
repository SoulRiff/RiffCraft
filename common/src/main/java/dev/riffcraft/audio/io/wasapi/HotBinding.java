package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;
import com.sun.jna.SymbolProvider;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 音频线程零分配 COM 调用：把一个只有 {@code static native} 方法（参数全是 long/int）的类，
 * 通过 JNA 直接映射绑定到某个接口 vtable 槽里的函数地址。
 *
 * <p>为什么：{@code Function.invokeInt(Object[])} 在 JNA 内部会复制参数数组、对 NativeMapped 参数新建上下文对象、
 * 对返回值装箱，每次调用都分配（见 {@code ComFakeVtableTest} 的测量）。直接映射的原始类型参数走 JNI 快速路径，不分配。
 * JNA 直接映射只能按"符号名"查函数，这里用 {@link Library#OPTION_SYMBOL_PROVIDER} 把方法名解析成 vtable 槽地址。
 *
 * <p>JNI 的 RegisterNatives 是按类绑定、进程内一次：第一个对象的槽地址被绑定；之后每个对象先比较自己的槽地址，
 * 相同（同一个 AudioSes.dll 实现，实际总是如此）才走直接映射，不同就走 {@link ComObject} 的 Function 回退路径
 * （会分配，但不会调错函数）。绑定失败同样回退。
 */
final class HotBinding {
    private final Class<?> directClass;
    private final String[] methods;
    private final int[] slots;
    private long[] bound;
    private Throwable failure;

    HotBinding(Class<?> directClass, String[] methods, int[] slots) {
        if (methods.length != slots.length) throw new IllegalArgumentException();
        this.directClass = directClass;
        this.methods = methods.clone();
        this.slots = slots.clone();
    }

    /** 读出 o 的相关槽地址（空槽抛 IllegalStateException）；必要时绑定；返回 o 能否走直接映射。 */
    synchronized boolean bindOrMatch(ComObject o) {
        long[] addrs = new long[slots.length];
        for (int i = 0; i < slots.length; i++) addrs[i] = o.slot(slots[i]);
        if (bound == null && failure == null) {
            try {
                Map<String, Long> table = new HashMap<>();
                for (int i = 0; i < methods.length; i++) table.put(methods[i], addrs[i]);
                SymbolProvider sp = new SymbolProvider() {
                    @Override public long getSymbolAddress(long handle, String name, SymbolProvider parent) {
                        Long a = table.get(name);
                        if (a == null) throw new UnsatisfiedLinkError("no vtable slot for " + name);
                        return a;
                    }
                    @Override public String toString() { return "vtbl:" + directClass.getName() + "@" + System.identityHashCode(this); }
                };
                // 宿主库只提供一个句柄；符号解析全部由 sp 完成。用进程里一定已加载的库。
                String host = Platform.isWindows() ? "kernel32" : Platform.C_LIBRARY_NAME;
                NativeLibrary lib = NativeLibrary.getInstance(host, Map.of(Library.OPTION_SYMBOL_PROVIDER, sp));
                Native.register(directClass, lib);
                bound = addrs;
            } catch (Throwable t) {
                failure = t;
            }
        }
        return bound != null && Arrays.equals(bound, addrs);
    }

    synchronized Throwable failure() { return failure; }

    /** 仅测试：解除绑定以便用另一组地址重新绑定。 */
    synchronized void unbindForTest() {
        if (bound != null) Native.unregister(directClass);
        bound = null;
        failure = null;
    }
}
