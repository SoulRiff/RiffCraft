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
        assertEquals(Reason.FORMAT, WasapiNotice.categorize("no supported exclusive format at 48000 Hz"));
        assertEquals(Reason.CRASH, WasapiNotice.categorize("disabled: previous run crashed during WASAPI (crash sentinel)"));
        assertEquals(Reason.ERROR, WasapiNotice.categorize("GetMixFormat: E_FAIL"));
        // 玩家自己关的独占 / 探测起点不是故障
        assertNull(WasapiNotice.categorize("disabled by user setting"));
        assertNull(WasapiNotice.categorize("skipped (probe starts at shared)"));
        assertNull(WasapiNotice.categorize(null));
        assertNull(WasapiNotice.categorize(""));
    }

    /** 终审 #4：设备被占用 / 不允许独占优先于"游戏设备"（整条回退原因里两种都可能出现）。 */
    @Test
    void inUseAndNotAllowedWinOverTheGameDeviceReason() {
        String both = "no WASAPI mode could be opened: capture exclusive: Initialize(exclusive): AUDCLNT_E_DEVICE_IN_USE; "
                + "render exclusive: output is the system default device (Minecraft may be using it)";
        assertEquals(Reason.DEVICE_IN_USE, WasapiNotice.categorize(both));
        assertEquals(Reason.EXCLUSIVE_NOT_ALLOWED, WasapiNotice.categorize(
                "render exclusive: output is the device Minecraft plays through; capture exclusive: IsFormatSupported: AUDCLNT_E_EXCLUSIVE_MODE_NOT_ALLOWED"));
    }

    /** 终审 #4：只有采样率真的不同才算 rate；其余"没有支持的独占格式"是 format。 */
    @Test
    void formatVersusRateMismatch() {
        assertEquals(Reason.FORMAT, WasapiNotice.categorize("no supported exclusive format"));
        assertEquals(Reason.FORMAT, WasapiNotice.categorize("IsFormatSupported: AUDCLNT_E_UNSUPPORTED_FORMAT"));
        assertEquals(Reason.FORMAT, WasapiNotice.categorize(
                "no supported exclusive format at 48000 Hz (render runs exclusive at 48000 Hz and capture must match it; no rate is accepted exclusively by both devices)"));
        assertEquals(Reason.FORMAT, WasapiNotice.categorize(
                "no supported exclusive format at 48000 Hz (render runs shared-low at 48000 Hz and capture must match it; capture mix is 48000 Hz)"));
        assertEquals(Reason.RATE_MISMATCH, WasapiNotice.categorize(
                "no supported exclusive format at 48000 Hz (render runs shared-low at 48000 Hz and capture must match it; capture mix is 44100 Hz, sample rates differ)"));
        assertEquals(Reason.RATE_MISMATCH, WasapiNotice.categorize("mix rates differ (capture 44100 Hz, render 48000 Hz)"));
    }

    @Test
    void everyReasonHasItsOwnLangKey() {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Reason r : Reason.values()) assertTrue(keys.add(r.langKey()));
        assertEquals(8, keys.size());
        assertEquals("gui.riffcraft.wasapi.reason.unstable", Reason.EXCLUSIVE_UNSTABLE.langKey());
        assertEquals("gui.riffcraft.wasapi.reason.format", Reason.FORMAT.langKey());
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

    /** 看门狗锁定写进模式链的原因归为"独占不稳定"，而且优先于渲染侧的"游戏设备"之类软原因。 */
    @Test
    void watchdogLockoutIsItsOwnReason() {
        assertEquals(Reason.EXCLUSIVE_UNSTABLE, WasapiNotice.categorize(WasapiBackend.UNSTABLE_REASON));
        ModeChain ren = new ModeChain(true, false), cap = new ModeChain(true, false);
        ren.fail(WasapiMode.EXCLUSIVE, WasapiBackend.UNSTABLE_REASON);
        ren.succeeded(WasapiMode.SHARED_LOW);
        cap.succeeded(WasapiMode.EXCLUSIVE);
        assertEquals(Reason.EXCLUSIVE_UNSTABLE, WasapiNotice.degradeReason(cap, ren));
        // 采集被锁、渲染因为是游戏设备本来就不独占：仍然报"独占不稳定"（玩家能做的是重试）
        ModeChain ren2 = new ModeChain(true, false), cap2 = new ModeChain(true, false);
        ren2.fail(WasapiMode.EXCLUSIVE, "output is the system default device (Minecraft may be using it)");
        ren2.succeeded(WasapiMode.SHARED_LOW);
        cap2.fail(WasapiMode.EXCLUSIVE, WasapiBackend.UNSTABLE_REASON);
        cap2.succeeded(WasapiMode.SHARED_LOW);
        assertEquals(Reason.EXCLUSIVE_UNSTABLE, WasapiNotice.degradeReason(cap2, ren2));
    }
}
