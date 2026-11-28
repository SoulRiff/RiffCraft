package dev.riffcraft.catalog;

import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.riffcraft.catalog.SpecLines.Style.*;
import static org.junit.jupiter.api.Assertions.*;

class SpecLinesTest {
    static final List<String> TELE_FIELDS = List.of("body", "neck", "fretboard", "pickups", "bridge", "controls", "hardware");

    @Test void shortWithoutShift() {
        List<SpecLines.Line> l = SpecLines.lines("telecastor", TELE_FIELDS, false);
        assertEquals(2, l.size());
        assertEquals(new SpecLines.Line("tooltip.riffcraft.telecastor.tagline", GOLD), l.get(0));
        assertEquals(new SpecLines.Line("tooltip.riffcraft.hold_shift", DARK_GRAY), l.get(1));
    }

    @Test void fullWithShiftInOrderSkippingMissing() {
        List<SpecLines.Line> l = SpecLines.lines("telecastor", TELE_FIELDS, true);
        assertEquals("tooltip.riffcraft.telecastor.tagline", l.get(0).key());
        assertEquals(1 + TELE_FIELDS.size(), l.size());
        for (int i = 0; i < TELE_FIELDS.size(); i++) {
            assertEquals("tooltip.riffcraft.telecastor.spec." + TELE_FIELDS.get(i), l.get(i + 1).key());
            assertEquals(GRAY, l.get(i + 1).style());
        }
        assertTrue(l.stream().noneMatch(x -> x.key().endsWith(".spec.top")));   // Telecastor 没有单独面板
    }

    @Test void fieldOrderIsCanonicalEvenIfGivenShuffled() {
        List<SpecLines.Line> l = SpecLines.lines("x", List.of("hardware", "body"), true);
        assertEquals("tooltip.riffcraft.x.spec.body", l.get(1).key());
        assertEquals("tooltip.riffcraft.x.spec.hardware", l.get(2).key());
    }
}
