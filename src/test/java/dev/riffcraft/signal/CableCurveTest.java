package dev.riffcraft.signal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CableCurveTest {
    @Test void sagsMostInTheMiddle() {
        assertEquals(1.0, CableCurve.y(1, 1, 0.5, 0), 1e-9);
        assertEquals(0.5, CableCurve.y(1, 1, 0.5, 0.5), 1e-9);
        assertEquals(1.0, CableCurve.y(1, 1, 0.5, 1), 1e-9);
    }

    @Test void neverGoesBelowTheFloor() {
        // 线本来会垂到 0.5，但地面顶在 0.8：贴在地面上方一点
        assertEquals(0.8 + CableCurve.FLOOR_GAP, CableCurve.onFloor(0.5, 0.8), 1e-9);
        // 线在地面上方：不动
        assertEquals(1.2, CableCurve.onFloor(1.2, 0.8), 1e-9);
        // 下面没有地面（悬空）：不动
        assertEquals(0.5, CableCurve.onFloor(0.5, Double.NEGATIVE_INFINITY), 1e-9);
    }
}
