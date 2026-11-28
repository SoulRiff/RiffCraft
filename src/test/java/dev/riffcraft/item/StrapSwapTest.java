package dev.riffcraft.item;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StrapSwapTest {
    @Test
    void attachToBare() {
        var r = StrapSwap.swap(null, "red", 1);
        assertTrue(r.changed());
        assertEquals("red", r.newGuitarStrap());
        assertEquals(0, r.cursorCountAfter());
        assertNull(r.toCursor());
        assertNull(r.toInventory());
    }

    @Test
    void swapSingleGoesToCursor() {
        var r = StrapSwap.swap("blue", "red", 1);
        assertEquals("red", r.newGuitarStrap());
        assertEquals("blue", r.toCursor());
        assertNull(r.toInventory());
    }

    @Test
    void swapWithStackReturnsOldToInventory() {
        var r = StrapSwap.swap("blue", "red", 5);
        assertEquals("red", r.newGuitarStrap());
        assertEquals(4, r.cursorCountAfter());
        assertEquals("blue", r.toInventory());
        assertNull(r.toCursor());
    }

    @Test
    void detachToEmptyCursor() {
        var r = StrapSwap.swap("blue", null, 0);
        assertTrue(r.changed());
        assertNull(r.newGuitarStrap());
        assertEquals("blue", r.toCursor());
    }

    @Test
    void nothingToDo() {
        assertFalse(StrapSwap.<String>swap(null, null, 0).changed());
    }
}
