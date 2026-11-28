package dev.riffcraft.client.play;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RemotePlayStatesTest {
    @Test
    void storesAndExpires() {
        RemotePlayStates s = new RemotePlayStates();
        s.put(7, true, 15, 100);
        assertTrue(s.playing(7, 110));
        assertEquals(1.0f, s.level(7, 110));
        s.expire(141);
        assertFalse(s.playing(7, 141));
    }

    @Test
    void clearRemovesAll() {
        RemotePlayStates s = new RemotePlayStates();
        s.put(1, true, 3, 0);
        s.clear();
        assertFalse(s.playing(1, 0));
        assertEquals(0f, s.level(1, 0));
    }
}
