package dev.riffcraft.guide;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MilestoneGateTest {
    private final MilestoneGate gate = new MilestoneGate();
    private final UUID u = UUID.randomUUID();

    @Test
    void unknownIdIgnored() {
        assertFalse(gate.accept(u, "disc_burned", true, 0));   // 服务端判定的 id 不接受客户端上报
        assertFalse(gate.accept(u, "xyz", true, 0));
        assertTrue(gate.accept(u, "amp_connected", true, 0));
    }

    @Test
    void requiresGuitarInOffhand() {
        assertFalse(gate.accept(u, "amp_connected", false, 0));
    }

    @Test
    void floodLimitedToTwoPerSecond() {
        int ok = 0;
        for (int i = 0; i < 5; i++) if (gate.accept(u, "pedal_in_chain", true, 0)) ok++;
        assertEquals(2, ok);
        assertTrue(gate.accept(u, "pedal_in_chain", true, 1001));
    }

    @Test
    void forgetClearsLimiter() {
        assertTrue(gate.accept(u, "amp_connected", true, 0));
        assertTrue(gate.accept(u, "amp_connected", true, 0));
        assertFalse(gate.accept(u, "amp_connected", true, 0));
        gate.forget(u);
        assertTrue(gate.accept(u, "amp_connected", true, 0));
        assertTrue(gate.accept(u, "amp_connected", true, 0));
    }

    @Test
    void firstNoteRequiresPlayingLevelAndGuitar() {
        assertFalse(Milestones.firstNote(true, 5, false));
        assertFalse(Milestones.firstNote(true, 0, true));
        assertFalse(Milestones.firstNote(false, 5, true));
        assertTrue(Milestones.firstNote(true, 5, true));
    }
}
