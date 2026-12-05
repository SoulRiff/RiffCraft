package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.wasapi.WasapiNotice.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WasapiNoticeTest {
    @Test
    void categorizesBackendReasons() {
        assertEquals(Reason.RENDER_IS_GAME_DEVICE, WasapiNotice.categorize("output is the device Minecraft plays through"));
        assertEquals(Reason.RENDER_IS_GAME_DEVICE, WasapiNotice.categorize("output is the system default device (Minecraft may be using it)"));
        assertEquals(Reason.DEVICE_IN_USE, WasapiNotice.categorize("capture: AUDCLNT_E_DEVICE_IN_USE"));
        assertEquals(Reason.EXCLUSIVE_NOT_ALLOWED, WasapiNotice.categorize("IsFormatSupported: AUDCLNT_E_EXCLUSIVE_MODE_NOT_ALLOWED"));
        assertEquals(Reason.RATE_MISMATCH, WasapiNotice.categorize("no supported exclusive format at 48000 Hz"));
        assertEquals(Reason.CRASH, WasapiNotice.categorize("disabled: previous run crashed during WASAPI (crash sentinel)"));
        assertEquals(Reason.ERROR, WasapiNotice.categorize("GetMixFormat: E_FAIL"));
        // 玩家自己关的独占 / 探测起点不是故障
        assertNull(WasapiNotice.categorize("disabled by user setting"));
        assertNull(WasapiNotice.categorize("skipped (probe starts at shared)"));
        assertNull(WasapiNotice.categorize(null));
        assertNull(WasapiNotice.categorize(""));
    }

    @Test
    void everyReasonHasItsOwnLangKey() {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Reason r : Reason.values()) assertTrue(keys.add(r.langKey()));
        assertEquals(6, keys.size());
    }

    @Test
    void degradeReasonLooksAtRenderThenCapture() {
        ModeChain ren = new ModeChain(true, false), cap = new ModeChain(true, false);
        ren.fail(WasapiMode.EXCLUSIVE, "output is the device Minecraft plays through");
        ren.succeeded(WasapiMode.SHARED_LOW);
        cap.succeeded(WasapiMode.EXCLUSIVE);
        assertEquals(Reason.RENDER_IS_GAME_DEVICE, WasapiNotice.degradeReason(cap, ren));
        // 两侧都独占：没有降级
        ModeChain ren2 = new ModeChain(true, false);
        ren2.succeeded(WasapiMode.EXCLUSIVE);
        assertNull(WasapiNotice.degradeReason(cap, ren2));
        // 玩家关了独占：不算降级
        ModeChain off = new ModeChain(false, false), off2 = new ModeChain(false, false);
        off.succeeded(WasapiMode.SHARED_LOW);
        off2.succeeded(WasapiMode.SHARED_LOW);
        assertNull(WasapiNotice.degradeReason(off2, off));
    }

    @Test
    void activeLineWithBothSidesExclusive() {
        State s = new State(Kind.ACTIVE, new Active(WasapiMode.EXCLUSIVE, WasapiMode.EXCLUSIVE, 3.0, null), 21.6, null);
        Line l = WasapiNotice.line(s);
        assertEquals(Kind.ACTIVE, l.kind());
        assertFalse(l.split());
        assertEquals(WasapiMode.EXCLUSIVE, l.modeB());
        assertEquals("3.0", l.period());
        assertEquals("22", l.roundTrip());
        assertNull(l.reason());
    }

    @Test
    void activeLineWithMixedModesIsSplitAndCarriesTheReason() {
        State s = new State(Kind.ACTIVE, new Active(WasapiMode.EXCLUSIVE, WasapiMode.SHARED_LOW, 10.0, Reason.DEVICE_IN_USE), 65.4, null);
        Line l = WasapiNotice.line(s);
        assertTrue(l.split());
        assertEquals(WasapiMode.EXCLUSIVE, l.modeA());
        assertEquals(WasapiMode.SHARED_LOW, l.modeB());
        assertEquals("10.0", l.period());
        assertEquals("65", l.roundTrip());
        assertEquals(Reason.DEVICE_IN_USE, l.reason());
    }

    @Test
    void fallbackAndIdleLines() {
        Line f = WasapiNotice.line(new State(Kind.FALLBACK, null, 0, Reason.CRASH));
        assertEquals(Kind.FALLBACK, f.kind());
        assertEquals(Reason.CRASH, f.reason());
        assertEquals(Kind.IDLE, WasapiNotice.line(State.IDLE).kind());
    }

    @Test
    void modeKeysMatchTheLangFile() {
        assertEquals("gui.riffcraft.wasapi.mode.shared_low", WasapiNotice.modeKey(WasapiMode.SHARED_LOW));
        assertEquals("gui.riffcraft.wasapi.mode.openal", WasapiNotice.modeKey(WasapiMode.OPENAL));
    }
}
