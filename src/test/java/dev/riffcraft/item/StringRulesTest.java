package dev.riffcraft.item;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StringRulesTest {
    @Test
    void wearAndBreak() {
        assertEquals(StringRules.MAX_LIFE - 1, StringRules.wear(StringRules.MAX_LIFE, 1));
        assertEquals(0, StringRules.wear(1, 5));                    // 不会变负
        assertTrue(StringRules.playable(1));
        assertFalse(StringRules.playable(0));
        assertFalse(StringRules.playable(null));                    // 没上弦
    }

    @Test
    void barShowsOnlyWhenWorn() {
        assertFalse(StringRules.barVisible(null));
        assertFalse(StringRules.barVisible(StringRules.MAX_LIFE));
        assertTrue(StringRules.barVisible(StringRules.MAX_LIFE / 2));
        assertEquals(13, StringRules.barWidth(StringRules.MAX_LIFE));
        assertEquals(0, StringRules.barWidth(0));
        assertEquals(7, StringRules.barWidth(StringRules.MAX_LIFE / 2), 1);
        assertEquals(100, StringRules.percent(StringRules.MAX_LIFE));
        assertEquals(50, StringRules.percent(StringRules.MAX_LIFE / 2));
    }

    @Test
    void wearsOnlyWhileSounding() {
        assertTrue(StringRules.wearsNow(true, 3));
        assertFalse(StringRules.wearsNow(true, 0));                 // 拿着琴但没出声
        assertFalse(StringRules.wearsNow(false, 9));
    }
}
