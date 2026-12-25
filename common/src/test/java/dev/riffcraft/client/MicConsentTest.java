package dev.riffcraft.client;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MicConsentTest {
    private final boolean[] granted = {false};
    private final List<Runnable> asked = new ArrayList<>();
    private int ran;

    private boolean run() { return MicConsent.run(() -> granted[0], asked::add, () -> granted[0] = true, () -> ran++); }

    @Test void nothingHappensUntilThePlayerAccepts() {
        assertFalse(run());
        assertEquals(0, ran);
        assertFalse(granted[0], "showing the screen is not consent");
        asked.get(0).run();   // 点了"启用音频输入"
        assertTrue(granted[0]);
        assertEquals(1, ran);
    }

    @Test void acceptedOnceIsNotAskedAgain() {
        granted[0] = true;
        assertTrue(run());
        assertEquals(1, ran);
        assertTrue(asked.isEmpty());
    }

    @Test void decliningLeavesItOffAndAsksNextTime() {
        run();
        run();
        assertEquals(2, asked.size());
        assertEquals(0, ran);
        assertFalse(granted[0]);
    }
}
