package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JitterGateTest {
    @Test
    void waitsForSafetyMarginBeforeFirstRead() {
        JitterGate g = new JitterGate();
        // 输入块 128、输出块 140：要攒够 128 + 140 才开始
        assertFalse(g.canRead(200, 140, 128));
        assertTrue(g.canRead(268, 140, 128));
    }

    @Test
    void afterUnderrunWaitsToRefillInsteadOfStuttering() {
        JitterGate g = new JitterGate();
        assertTrue(g.canRead(300, 140, 128));
        assertFalse(g.canRead(100, 140, 128));   // 不够一块：断流
        assertFalse(g.canRead(150, 140, 128));   // 虽然够一块了，但还没攒够安全余量
        assertTrue(g.canRead(270, 140, 128));
    }

    @Test
    void steadyStateReadsWhenEnough() {
        JitterGate g = new JitterGate();
        assertTrue(g.canRead(268, 140, 128));
        assertTrue(g.canRead(150, 140, 128));    // 已经在播：够一块就读
    }
}
