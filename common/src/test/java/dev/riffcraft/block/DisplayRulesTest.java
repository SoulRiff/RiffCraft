package dev.riffcraft.block;

import org.junit.jupiter.api.Test;

import static dev.riffcraft.block.DisplayRules.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class DisplayRulesTest {
    @Test void placeWhenEmpty() { assertEquals(PLACE, DisplayRules.decide(false, true, false)); }
    @Test void takeWhenFull() { assertEquals(TAKE, DisplayRules.decide(true, false, true)); }
    @Test void noneWhenFullAndHoldingGuitar() { assertEquals(NONE, DisplayRules.decide(true, true, false)); }
    @Test void noneWhenEmptyAndEmptyHand() { assertEquals(NONE, DisplayRules.decide(false, false, true)); }
    @Test void noneWhenEmptyAndHoldingOther() { assertEquals(NONE, DisplayRules.decide(false, false, false)); }

    @Test
    void dropsOnRemove() {
        assertTrue(DisplayRules.dropOnRemove(false));
        assertFalse(DisplayRules.dropOnRemove(true));
    }

    @Test
    void upperHalfBreaksBoth() {
        assertEquals(-1, DisplayRules.otherHalf(true));
        assertEquals(1, DisplayRules.otherHalf(false));
    }
}
