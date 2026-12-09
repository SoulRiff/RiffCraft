package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;

/**
 * 一个 COM 接口指针：按 vtable 序号调用（{@code this} 作为第一个参数）+ Release。
 *
 * <p>{@link #invoke} 走 JNA {@link Function#invokeInt}，每次分配（变参数组、装箱），只用于冷路径。
 * 音频线程上的调用见 {@link HotBinding}。不是线程安全的；Release 后所有调用返回 E_POINTER，不再碰原生内存。
 */
public class ComObject {
    static final int MAX_SLOTS = 32;
    private static final int CC = Platform.isWindows() && !Platform.is64Bit() ? Function.ALT_CONVENTION : Function.C_CONVENTION;

    private Pointer self;
    private final Pointer vtbl;
    private final Function[] fns = new Function[MAX_SLOTS];

    public ComObject(Pointer self) {
        if (Native.POINTER_SIZE != 8) throw new UnsupportedOperationException("64-bit only");
        if (self == null || Pointer.nativeValue(self) == 0) throw new IllegalArgumentException("null COM pointer");
        Pointer v = self.getPointer(0);
        if (v == null) throw new IllegalStateException("COM object has null vtable");
        this.self = self;
        this.vtbl = v;
    }

    public final Pointer pointer() { return self; }

    public final boolean released() { return self == null; }

    /** 槽 idx 的函数地址；空槽抛 IllegalStateException（防止跳到 0 崩溃）。 */
    final long slot(int idx) {
        if (idx < 0 || idx >= MAX_SLOTS) throw new IllegalArgumentException("vtable index " + idx);
        long a = vtbl.getLong(WasapiVtable.slotOffset(idx, 8));
        if (a == 0) throw new IllegalStateException("null vtable slot " + idx);
        return a;
    }

    final Function function(int idx) {
        Function f = fns[idx];
        if (f == null) {
            f = Function.getFunction(new Pointer(slot(idx)), CC);
            fns[idx] = f;
        }
        return f;
    }

    /** 冷路径：调用 vtable[idx](this, args...)，返回 HRESULT（或 ULONG）。Release 后返回 E_POINTER。 */
    public final int invoke(int idx, Object... args) {
        if (self == null) return WasapiIds.E_POINTER;
        Object[] a = new Object[args.length + 1];
        a[0] = self;
        System.arraycopy(args, 0, a, 1, args.length);
        return function(idx).invokeInt(a);
    }

    /** IUnknown::QueryInterface — vtable 0。成功返回新接口指针（调用者负责 Release）。 */
    public final ComResult<Pointer> queryInterface(Pointer iid) {
        Memory out = new Memory(8);
        out.setLong(0, 0);
        int hr = invoke(WasapiVtable.IUnknown.QUERY_INTERFACE, iid, out);
        Pointer p = out.getPointer(0);
        return hr >= 0 && p != null ? ComResult.of(hr, p) : ComResult.fail(hr >= 0 ? WasapiIds.E_POINTER : hr);
    }

    /** IUnknown::Release — vtable 2。幂等：第二次起返回 0 且不调用。 */
    public int release() {
        if (self == null) return 0;
        int r = function(WasapiVtable.IUnknown.RELEASE).invokeInt(new Object[]{self});
        self = null;
        return r;
    }

    /** 冷路径工具：读一个 out 参数里的接口指针。 */
    static Pointer outPointer(Memory out) { return out.getPointer(0); }

    static Memory outSlot() {
        Memory m = new Memory(8);
        m.setLong(0, 0);
        return m;
    }
}
