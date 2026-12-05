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
                checkCoversNatives(directClass, table);
                SymbolProvider sp = new VtableSymbolProvider(directClass.getName(), table);
                // 宿主库提供一个句柄；Direct 类的方法由 sp 解析成槽地址，其他名字（JNA 自己要的，如 Windows 上 kernel32 的
                // GetLastError）交给宿主库的默认解析。用进程里一定已加载的库。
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

    /**
     * 把 Direct 类的方法名解析成 vtable 槽地址；<b>别的名字交给 parent</b>（JNA 的默认解析，在宿主库里查真实导出）。
     *
     * <p>为什么必须委托：JNA 5.14 的 {@code NativeLibrary} 构造函数在 Windows 上、库名是 "kernel32" 时，会预先建一个
     * {@code GetLastError} 的 {@code Function}（JNA 的特殊处理：直接返回 JNA 保存的 last-error），而 {@code Function} 的构造
     * 函数会通过本库的 SymbolProvider 查 "GetLastError" 的地址。以前这里对未知名字抛 UnsatisfiedLinkError，
     * 于是 {@code NativeLibrary.getInstance} 在 Windows 上必然失败（"no vtable slot for GetLastError"），三个接口都退回慢路径。
     * Mac/Linux 不建这个函数，所以只在真机上出现。
     *
     * <p>委托不会让 Direct 方法误绑到同名导出：表里的名字总是先命中；绑定前 {@link #checkCoversNatives} 保证 Direct 类的
     * 每个 native 方法都在表里。
     */
    static final class VtableSymbolProvider implements SymbolProvider {
        private final String owner;
        private final Map<String, Long> table;

        VtableSymbolProvider(String owner, Map<String, Long> table) {
            this.owner = owner;
            this.table = Map.copyOf(table);
        }

        @Override public long getSymbolAddress(long handle, String name, SymbolProvider parent) {
            Long a = table.get(name);
            if (a != null) return a;
            if (parent == null) throw new UnsatisfiedLinkError("no vtable slot for " + name + " and no parent provider");
            return parent.getSymbolAddress(handle, name, null);
        }

        @Override public String toString() { return "vtbl:" + owner + "@" + System.identityHashCode(this); }
    }

    /** Direct 类里每个 native 方法都必须有槽（否则委托会把它绑到宿主库的同名导出，或者绑不上）。 */
    static void checkCoversNatives(Class<?> directClass, Map<String, Long> table) {
        for (java.lang.reflect.Method m : directClass.getDeclaredMethods()) {
            if (!java.lang.reflect.Modifier.isNative(m.getModifiers())) continue;
            if (!table.containsKey(m.getName()))
                throw new IllegalStateException("native method " + m.getName() + " of " + directClass.getName() + " has no vtable slot");
            if (m.getExceptionTypes().length != 0)
                throw new IllegalStateException("hot method " + m.getName() + " must not declare exceptions (LastErrorException adds last-error handling)");
        }
    }

    /** Direct 类的每个 native 方法都有槽、都没有声明异常（测试用；绑定时也会检查）。 */
    void checkCoverage() {
        Map<String, Long> t = new HashMap<>();
        for (String m : methods) t.put(m, 0L);
        checkCoversNatives(directClass, t);
    }

    /** 仅测试：解除绑定以便用另一组地址重新绑定。 */
    synchronized void unbindForTest() {
        if (bound != null) Native.unregister(directClass);
        bound = null;
        failure = null;
    }
}
