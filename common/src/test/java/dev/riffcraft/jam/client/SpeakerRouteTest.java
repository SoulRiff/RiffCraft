package dev.riffcraft.jam.client;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpeakerRouteTest {
    private static final Vec3 L = new Vec3(1, 0, 0), R = new Vec3(-1, 0, 0);

    @Test void centeredIsEqualPower() {
        SpeakerRoute r = SpeakerRoute.of(L, R, 0, false);
        assertEquals(r.gainL(), r.gainR(), 1e-6f);
        assertEquals(0.7071f, r.gainL(), 1e-4f);
        assertEquals(L, r.left());
        assertEquals(R, r.right());
        assertFalse(r.unattenuated());
    }

    @Test void fullLeftAtFourBlocks() {
        for (double lat : new double[]{-4, -9}) {
            SpeakerRoute r = SpeakerRoute.of(L, R, lat, true);
            assertEquals(1f, r.gainL(), 1e-6f);
            assertEquals(0f, r.gainR(), 1e-6f);
            assertTrue(r.unattenuated());
        }
    }

    @Test void fullRightAtFourBlocks() {
        SpeakerRoute r = SpeakerRoute.of(L, R, 7, false);
        assertEquals(0f, r.gainL(), 1e-6f);
        assertEquals(1f, r.gainR(), 1e-6f);
    }

    @Test void equalPowerAcrossTheStage() {
        for (double lat = -4; lat <= 4; lat += 0.25) {
            SpeakerRoute r = SpeakerRoute.of(L, R, lat, false);
            assertEquals(1.0, r.gainL() * r.gainL() + r.gainR() * r.gainR(), 1e-5);
        }
    }
}
