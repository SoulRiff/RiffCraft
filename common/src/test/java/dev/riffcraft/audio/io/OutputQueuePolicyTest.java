package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OutputQueuePolicyTest {
    private final OutputQueuePolicy p = new OutputQueuePolicy(2, 4);

    @Test
    void shouldDrop_atMax() {
        assertFalse(p.shouldDrop(3));
        assertTrue(p.shouldDrop(4));
    }

    @Test
    void needsRestart_whenStoppedWithData() {
        assertTrue(p.needsRestart(false, 1));
        assertFalse(p.needsRestart(true, 1));
        assertFalse(p.needsRestart(false, 0));
    }
}
