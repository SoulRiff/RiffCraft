package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Library;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;
import com.sun.jna.SymbolProvider;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Windows 真机上的绑定失败（"no vtable slot for GetLastError"）：JNA 5.14 在 Windows 上给名为 kernel32 的
 * NativeLibrary 预建 GetLastError 的 Function，查地址走的是我们的 SymbolProvider。非 vtable 名字必须交给 parent。
 */
class HotBindingTest {
    @Test void nonVtableNameDelegatesToParent() {
        HotBinding.VtableSymbolProvider sp = new HotBinding.VtableSymbolProvider("t", Map.of("captureGetBuffer", 0x1234L));
        List<String> asked = new ArrayList<>();
        SymbolProvider parent = (h, name, p) -> { asked.add(name + "@" + h); return 0xBEEFL; };
        assertEquals(0xBEEFL, sp.getSymbolAddress(77, "GetLastError", parent));
        assertEquals(List.of("GetLastError@77"), asked);
    }

    @Test void vtableNameWinsAndNeverAsksParent() {
        HotBinding.VtableSymbolProvider sp = new HotBinding.VtableSymbolProvider("t", Map.of("captureGetBuffer", 0x1234L));
        SymbolProvider parent = (h, name, p) -> { throw new AssertionError("parent asked for " + name); };
        assertEquals(0x1234L, sp.getSymbolAddress(1, "captureGetBuffer", parent));
    }

    @Test void noParentStillFailsClearly() {
        HotBinding.VtableSymbolProvider sp = new HotBinding.VtableSymbolProvider("t", Map.of());
        UnsatisfiedLinkError e = assertThrows(UnsatisfiedLinkError.class, () -> sp.getSymbolAddress(1, "GetLastError", null));
        assertTrue(e.getMessage().contains("GetLastError"));
    }

    /** 真 JNA：用我们的 provider 建库，再查一个真实导出（Windows 上 JNA 自己查 GetLastError 就是这条路）。修复前抛 UnsatisfiedLinkError。 */
    @Test void realJnaLibraryResolvesHostExportsThroughTheProvider() {
        HotBinding.VtableSymbolProvider sp = new HotBinding.VtableSymbolProvider("t", Map.of("captureGetBuffer", 0x1234L));
        String host = Platform.isWindows() ? "kernel32" : Platform.C_LIBRARY_NAME;
        String export = Platform.isWindows() ? "GetLastError" : "getpid";
        NativeLibrary lib = NativeLibrary.getInstance(host, Map.of(Library.OPTION_SYMBOL_PROVIDER, sp));
        assertNotEquals(0L, com.sun.jna.Pointer.nativeValue(lib.getFunction(export)));
    }

    static final class Covered { static native int a(long self); }
    static final class Uncovered { static native int a(long self); static native int b(long self); }
    static final class Throws { static native int a(long self) throws com.sun.jna.LastErrorException; }

    @Test void everyNativeMethodNeedsASlotAndNoLastErrorHandling() {
        HotBinding.checkCoversNatives(Covered.class, Map.of("a", 1L));
        assertThrows(IllegalStateException.class, () -> HotBinding.checkCoversNatives(Uncovered.class, Map.of("a", 1L)));
        assertThrows(IllegalStateException.class, () -> HotBinding.checkCoversNatives(Throws.class, Map.of("a", 1L)));
    }

    @Test void productionDirectClassesAreFullyCovered() {
        for (HotBinding b : new HotBinding[]{AudioCaptureClient.BINDING, AudioRenderClient.BINDING, AudioClient.BINDING})
            assertDoesNotThrow(b::checkCoverage);
    }
}
