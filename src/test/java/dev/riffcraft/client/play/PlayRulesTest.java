package dev.riffcraft.client.play;

import org.junit.jupiter.api.Test;

import static dev.riffcraft.client.play.PlayRules.Verdict.*;
import static org.junit.jupiter.api.Assertions.*;

class PlayRulesTest {
    @Test
    void check() {
        assertEquals(OK, PlayRules.check(true, false, true));
        assertEquals(NEED_PICK_IN_MAIN_HAND, PlayRules.check(false, false, true));
        assertEquals(GUITAR_MUST_BE_OFFHAND, PlayRules.check(false, true, false));
        assertEquals(NO_GUITAR, PlayRules.check(true, false, false));
    }

    @Test
    void mustStop() {
        assertTrue(PlayRules.mustStop(true, NEED_PICK_IN_MAIN_HAND, false, false));
        assertTrue(PlayRules.mustStop(true, OK, true, false));
        assertTrue(PlayRules.mustStop(true, OK, false, true));
        assertFalse(PlayRules.mustStop(true, OK, false, false));
        assertFalse(PlayRules.mustStop(false, NO_GUITAR, false, false));
    }

    @Test
    void unstrungGuitarCannotPlay() {
        assertEquals(PlayRules.Verdict.NEED_STRINGS, PlayRules.check(true, false, true, false));
        assertEquals(PlayRules.Verdict.OK, PlayRules.check(true, false, true, true));
        assertEquals(PlayRules.Verdict.NEED_PICK_IN_MAIN_HAND, PlayRules.check(false, false, true, false));
    }
}
