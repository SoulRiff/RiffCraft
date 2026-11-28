package dev.riffcraft.signal;

import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.riffcraft.signal.CableType.*;
import static dev.riffcraft.signal.Jack.*;
import static org.junit.jupiter.api.Assertions.*;

class JackRulesTest {
    @Test void instrumentCables() {
        assertTrue(JackRules.canConnect(INSTRUMENT_3M, OUT, IN));
        assertTrue(JackRules.canConnect(INSTRUMENT_3M, IN, OUT));
        assertFalse(JackRules.canConnect(INSTRUMENT_3M, OUT, OUT));
        assertFalse(JackRules.canConnect(PATCH, SPEAKER_OUT, SPEAKER_IN));
    }

    @Test void speakerCables() {
        assertTrue(JackRules.canConnect(SPEAKER, SPEAKER_OUT, SPEAKER_IN));
        assertFalse(JackRules.canConnect(SPEAKER, OUT, IN));
    }

    @Test void occupancy() {
        assertFalse(JackRules.free(IN, 5, List.of(new long[]{5, IN.ordinal()})));
        assertTrue(JackRules.free(OUT, 5, List.of(new long[]{5, IN.ordinal()})));
    }

    @Test void lengths() {
        assertEquals(8, INSTRUMENT_3M.maxLength());
        assertEquals(16, INSTRUMENT_6M.maxLength());
        assertEquals(2, PATCH.maxLength());
        assertEquals(6, SPEAKER.maxLength());
    }
}
