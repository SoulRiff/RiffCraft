package dev.riffcraft.block;

import dev.riffcraft.audio.dsp.AmpVoicing;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PanelRulesTest {
    @Test
    void everyVoicingPanelCoversAllParams() {
        for (AmpVoicing v : AmpVoicing.values()) {
            int[] seen = new int[6];
            for (int i : ComboRules.order(v)) seen[i]++;
            for (int c : seen) assertEquals(1, c, v.name());
            assertEquals(6, ComboRules.names(v).length);
        }
        assertEquals("cut", ComboRules.names(AmpVoicing.CHIME)[4]);
        assertEquals(4, ComboRules.order(AmpVoicing.CHIME)[4]);
        assertEquals("presence", ComboRules.names(AmpVoicing.BRIT)[4]);
    }
}
