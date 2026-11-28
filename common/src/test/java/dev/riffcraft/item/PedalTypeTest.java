package dev.riffcraft.item;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PedalTypeTest {
    @Test
    void newPedals() {
        assertEquals("pedal_squeeze_cp", PedalType.COMPRESSOR.itemId());
        assertEquals("pedal_shimmer_ch", PedalType.CHORUS.itemId());
        assertEquals("pedal_truenote_tu", PedalType.TUNER.itemId());
        assertEquals(3, PedalType.COMPRESSOR.knobCount());
        assertEquals(3, PedalType.CHORUS.knobCount());
        assertEquals(0, PedalType.TUNER.knobCount());
        assertEquals("knob.riffcraft.sustain", PedalType.COMPRESSOR.knobKey(0));
        assertEquals(0.5f, PedalType.CHORUS.defaultValue(2));
    }

    @Test
    void oldOrdinalsUnchanged() {   // 存档按物品 id 存，但枚举顺序也别动旧的
        assertEquals(0, PedalType.OVERDRIVE.ordinal());
        assertEquals(3, PedalType.REVERB.ordinal());
    }
}
