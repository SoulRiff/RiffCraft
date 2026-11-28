package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SilenceDetectorTest {
    private static final long S = 1_000_000_000L;

    @Test
    void exactZeroForThreeSecondsIsSilent() {
        SilenceDetector d = new SilenceDetector();
        d.onBlock(0f, 0);
        d.onBlock(0f, 2 * S);
        assertFalse(d.silent(2 * S));
        d.onBlock(0f, 3 * S + 1);
        assertTrue(d.silent(3 * S + 1));
    }

    @Test
    void anySignalResets() {
        SilenceDetector d = new SilenceDetector();
        d.onBlock(0f, 0);
        d.onBlock(1e-6f, 2 * S);   // 底噪也算有信号：说明设备确实在送数据
        d.onBlock(0f, 4 * S);
        assertFalse(d.silent(4 * S));
        assertTrue(d.silent(5 * S + 1));
    }

    @Test
    void noBlocksYetIsNotSilent() {
        assertFalse(new SilenceDetector().silent(10 * S));
    }
}
