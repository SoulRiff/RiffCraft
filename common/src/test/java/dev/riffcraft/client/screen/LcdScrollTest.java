package dev.riffcraft.client.screen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LcdScrollTest {
    @Test
    void showsBothEnds() {
        int over = 60, end = LcdScroll.HOLD_MS + over * LcdScroll.MS_PER_PIXEL;
        assertEquals(0, LcdScroll.offset(over, 0));
        assertEquals(0, LcdScroll.offset(over, LcdScroll.HOLD_MS));
        assertEquals(30, LcdScroll.offset(over, LcdScroll.HOLD_MS + 30L * LcdScroll.MS_PER_PIXEL));
        assertEquals(over, LcdScroll.offset(over, end));
        assertEquals(over, LcdScroll.offset(over, end + LcdScroll.HOLD_MS - 1), "末尾停住，看得完");
        assertEquals(0, LcdScroll.offset(over, end + LcdScroll.HOLD_MS), "从头再来");
    }

    @Test
    void shortTextStays() {
        assertEquals(0, LcdScroll.offset(0, 12345));
        assertEquals(0, LcdScroll.offset(-9, 12345));
    }
}
