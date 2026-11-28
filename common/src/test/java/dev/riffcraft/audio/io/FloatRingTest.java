package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FloatRingTest {
    @Test
    void writeStopsWhenFull() {
        FloatRing r = new FloatRing(4);
        assertEquals(4, r.write(new float[]{1, 2, 3, 4, 5}, 5));
        assertEquals(4, r.available());
    }

    @Test
    void wrapsAroundCorrectly() {
        FloatRing r = new FloatRing(4);
        r.write(new float[]{1, 2, 3}, 3);
        float[] out = new float[2];
        assertEquals(2, r.read(out, 2));
        assertArrayEquals(new float[]{1, 2}, out);
        r.write(new float[]{4, 5, 6}, 3);   // 跨尾部回绕
        float[] all = new float[4];
        assertEquals(4, r.read(all, 4));
        assertArrayEquals(new float[]{3, 4, 5, 6}, all);
        assertEquals(0, r.available());
    }

    @Test
    void skipDropsOldest() {
        FloatRing r = new FloatRing(8);
        r.write(new float[]{1, 2, 3, 4, 5}, 5);
        r.skip(3);
        assertEquals(2, r.available());
        float[] out = new float[2];
        r.read(out, 2);
        assertArrayEquals(new float[]{4, 5}, out);
    }

    @Test
    void readReturnsOnlyAvailable() {
        FloatRing r = new FloatRing(8);
        r.write(new float[]{7}, 1);
        float[] out = new float[3];
        assertEquals(1, r.read(out, 3));
        assertEquals(7f, out[0]);
    }
}
