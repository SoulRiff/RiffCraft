package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ModeChainTest {
    @Test void fullOrder() {
        ModeChain c = new ModeChain(true, false);
        assertEquals(WasapiMode.EXCLUSIVE, c.next());
        c.fail(WasapiMode.EXCLUSIVE, "device busy");
        assertEquals(WasapiMode.SHARED_LOW, c.next());
        c.fail(WasapiMode.SHARED_LOW, "no IAudioClient3");
        assertEquals(WasapiMode.SHARED, c.next());
        c.fail(WasapiMode.SHARED, "format");
        assertEquals(WasapiMode.OPENAL, c.next());
        assertEquals(WasapiMode.OPENAL, c.next()); // 终点保持
    }

    @Test void skipsExclusiveWhenDisabled() {
        ModeChain c = new ModeChain(false, false);
        assertEquals(WasapiMode.SHARED_LOW, c.next());
        assertTrue(c.summary().contains("exclusive"));
        assertTrue(c.reason(WasapiMode.EXCLUSIVE).contains("disabled"));
    }

    @Test void skipsAllWasapiWhenSentinel() {
        ModeChain c = new ModeChain(true, true);
        assertEquals(WasapiMode.OPENAL, c.next());
        assertNotNull(c.reason(WasapiMode.EXCLUSIVE));
        assertNotNull(c.reason(WasapiMode.SHARED_LOW));
        assertNotNull(c.reason(WasapiMode.SHARED));
        assertTrue(c.reason(WasapiMode.SHARED).contains("crash"));
    }

    @Test void recordsReasonsAndSummarises() {
        ModeChain c = new ModeChain(true, false);
        c.next(); c.fail(WasapiMode.EXCLUSIVE, "AUDCLNT_E_DEVICE_IN_USE");
        c.next(); c.succeeded(WasapiMode.SHARED_LOW);
        assertEquals("AUDCLNT_E_DEVICE_IN_USE", c.reason(WasapiMode.EXCLUSIVE));
        assertEquals(WasapiMode.SHARED_LOW, c.active());
        String s = c.summary();
        assertTrue(s.contains("AUDCLNT_E_DEVICE_IN_USE"), s);
        assertTrue(s.contains("shared-low"), s);
    }

    @Test void activeIsNullBeforeSuccess() {
        assertNull(new ModeChain(true, false).active());
    }

    @Test void exclusiveOnlyFailsStillReachesOpenAl() {
        ModeChain c = new ModeChain(true, false);
        for (WasapiMode m : new WasapiMode[]{WasapiMode.EXCLUSIVE, WasapiMode.SHARED_LOW, WasapiMode.SHARED}) {
            assertEquals(m, c.next());
            c.fail(m, "x");
        }
        assertEquals(WasapiMode.OPENAL, c.next());
        c.succeeded(WasapiMode.OPENAL);
        assertTrue(c.summary().contains("openal"));
    }
}
