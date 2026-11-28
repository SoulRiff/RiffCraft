package dev.riffcraft.block;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ComboRulesTest {
    @Test
    void cabinetsFor() {
        assertEquals(1, ComboRules.cabinetsFor(true, 0));   // 不接箱体也出声
        assertEquals(2, ComboRules.cabinetsFor(true, 1));
        assertEquals(2, ComboRules.cabinetsFor(true, 2));
        assertEquals(0, ComboRules.cabinetsFor(false, 0));  // 箱头不接箱体仍然没声音
        assertEquals(2, ComboRules.cabinetsFor(false, 2));
    }

    @Test
    void cleanPanelCoversAllParams() {
        int[] seen = new int[6];
        for (int i : ComboRules.CLEAN_US_ORDER) seen[i]++;
        for (int c : seen) assertEquals(1, c);
        assertEquals(6, ComboRules.CLEAN_US_NAMES.length);
    }
}
