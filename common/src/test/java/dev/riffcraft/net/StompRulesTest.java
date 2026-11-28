package dev.riffcraft.net;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StompRulesTest {
    @Test
    void validates() {
        assertTrue(StompRules.valid(100, 0, 3, true));
        assertFalse(StompRules.valid(33 * 33, 0, 3, true));
        assertFalse(StompRules.valid(100, 3, 3, true));
        assertFalse(StompRules.valid(100, -1, 3, true));
        assertFalse(StompRules.valid(100, 0, 3, false));
    }
}
