package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LatencyEstimateTest {
    @Test
    void framesToMs_128at48k() {
        assertEquals(2.6667, LatencyEstimate.framesToMs(128, 48000f), 1e-3);
    }

    @Test
    void totalMs_sums() {
        assertEquals(20.67, new LatencyEstimate(2.67, 2.67, 5.33, 10).totalMs(), 1e-9);
    }
}
