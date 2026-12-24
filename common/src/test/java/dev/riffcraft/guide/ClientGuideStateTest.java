package dev.riffcraft.guide;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ClientGuideStateTest {
    @Test
    void hintOncePerLaunch() {
        ClientGuideState s = new ClientGuideState();
        assertFalse(s.shouldHint(true, true));
        assertFalse(s.shouldHint(false, false));
        assertTrue(s.shouldHint(true, false));
        assertFalse(s.shouldHint(true, false));
    }

    @Test
    void reportOncePerWorld() {
        ClientGuideState s = new ClientGuideState();
        assertTrue(s.shouldReport("amp_connected"));
        assertFalse(s.shouldReport("amp_connected"));
        assertTrue(s.shouldReport("pedal_in_chain"));
        s.resetWorld();
        assertTrue(s.shouldReport("amp_connected"));
        assertFalse(s.shouldHint(true, true));
    }
}
