package dev.riffcraft.client.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 刻录机会动的部分：唱盘角度只由同步的服务器时钟决定（F17），刻纹头按进度平滑追上（本机时间，纯视觉）。 */
class BurnerVisualsTest {
    @Test
    void platterAngleFromServerClockOnly() {
        assertEquals(0f, BurnerVisuals.platterDeg(0));
        assertEquals(180f, BurnerVisuals.platterDeg(900), 1e-4);
        assertEquals(BurnerVisuals.platterDeg(123_456), BurnerVisuals.platterDeg(123_456 + 1800 * 7), 1e-4);
        assertEquals(BurnerVisuals.platterDeg(-450), 270f, 1e-4);
    }

    @Test
    void headTargetFollowsProgress() {
        assertEquals(0f, BurnerVisuals.headTarget(0));
        assertEquals(0.5f, BurnerVisuals.headTarget(2));
        assertEquals(1f, BurnerVisuals.headTarget(4));
        assertEquals(1f, BurnerVisuals.headTarget(9), "clamped");
    }

    @Test
    void headSmoothingIsExponential() {
        assertEquals(0f, BurnerVisuals.approach(0f, 1f, 0));
        assertEquals(0f, BurnerVisuals.approach(0f, 1f, -50), "clock going backwards does nothing");
        float a = BurnerVisuals.approach(0f, 1f, 200);
        assertEquals(1 - Math.exp(-1), a, 1e-4, "one time constant (0.2 s)");
        assertTrue(BurnerVisuals.approach(0f, 1f, 100) < a);
        assertEquals(1f, BurnerVisuals.approach(0f, 1f, 5000), 1e-4);
        assertEquals(0.25f, BurnerVisuals.approach(1f, 0.25f, 10_000), 1e-4);
    }
}
