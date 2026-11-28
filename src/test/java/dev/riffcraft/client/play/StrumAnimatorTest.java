package dev.riffcraft.client.play;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StrumAnimatorTest {
    private static float range(float level) {
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < 1000; i++) {
            float v = StrumAnimator.armPitch(level, i / 1000.0);
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        return max - min;
    }

    @Test
    void silentRestsAboveStrings() {
        assertEquals(-0.35f, StrumAnimator.armPitch(0f, 1.234));
    }

    @Test
    void loudStrumsFullRange() {
        assertEquals(2 * 0.45f, range(1f), 0.02f);
    }

    @Test
    void quieterStrumsSmaller() {
        assertTrue(range(0.05f) < range(1f));
    }
}
