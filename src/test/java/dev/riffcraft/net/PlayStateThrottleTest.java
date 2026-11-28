package dev.riffcraft.net;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayStateThrottleTest {
    @Test
    void throttlesLevelButNotStateChanges() {
        PlayStateThrottle t = new PlayStateThrottle();
        assertTrue(t.shouldSend(true, 3, 0));
        assertFalse(t.shouldSend(true, 3, 1));
        assertFalse(t.shouldSend(true, 5, 2));
        assertTrue(t.shouldSend(true, 5, 4));
        assertTrue(t.shouldSend(false, 5, 5));
    }

    @Test
    void resendsPeriodicallyWhilePlaying() {
        PlayStateThrottle t = new PlayStateThrottle();
        assertTrue(t.shouldSend(true, 3, 0));
        assertFalse(t.shouldSend(true, 3, 19));
        assertTrue(t.shouldSend(true, 3, 20));
    }
}
