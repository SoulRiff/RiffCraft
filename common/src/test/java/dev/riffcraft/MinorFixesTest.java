package dev.riffcraft;

import dev.riffcraft.block.CabinetCount;
import dev.riffcraft.net.RateLimiter;
import dev.riffcraft.net.StompRules;
import dev.riffcraft.ui.KnobMath;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MinorFixesTest {
    @Test
    void nanKnobValuesAreSanitized() {
        assertEquals(0f, KnobMath.sanitize(Float.NaN));
        assertEquals(1f, KnobMath.sanitize(Float.POSITIVE_INFINITY));
        assertEquals(0f, KnobMath.sanitize(Float.NEGATIVE_INFINITY));
        assertEquals(0.3f, KnobMath.sanitize(0.3f));
        assertEquals(0f, KnobMath.drag(Float.NaN, 0));
    }

    @Test
    void cabinetOnStackAndCableCountedOnce() {
        assertEquals(1, CabinetCount.count(List.of(5L), List.of(5L), 2));        // 同一台：叠放 + 音箱线
        assertEquals(2, CabinetCount.count(List.of(5L), List.of(9L), 2));
        assertEquals(2, CabinetCount.count(List.of(5L, 6L), List.of(9L), 2));    // 最多 2
        assertEquals(0, CabinetCount.count(List.of(), List.of(), 2));
    }

    @Test
    void rateLimiter() {
        RateLimiter r = new RateLimiter(25, 1000);
        int ok = 0;
        for (int i = 0; i < 100; i++) if (r.allow(i)) ok++;           // 100 个包在 100 ms 内
        assertEquals(25, ok);
        assertTrue(r.allow(1100));                                     // 下一个窗口恢复
    }

    @Test
    void stompNeedsGuitarAndNotSpectator() {
        assertTrue(StompRules.valid(1, 0, 3, true, false, true));
        assertFalse(StompRules.valid(1, 0, 3, true, true, true));      // 旁观者
        assertFalse(StompRules.valid(1, 0, 3, true, false, false));    // 没拿吉他
    }
}
