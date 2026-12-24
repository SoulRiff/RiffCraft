package dev.riffcraft.jam.record;

import dev.riffcraft.jam.net.SongPayloads.ArmState;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Song;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static dev.riffcraft.jam.record.ArmDot.State.*;
import static org.junit.jupiter.api.Assertions.*;

class ArmDotTest {
    static final BlockPos POS = new BlockPos(1, 64, 1);
    static final UUID ME = new UUID(0, 1), OTHER = new UUID(0, 2);

    static SongState desk(UUID rec, RecPhase ph) {
        return new SongState(POS, Song.create(new UUID(9, 9), ME), rec, ph, 0);
    }

    @Test void noReservationIsNone() {
        assertEquals(NONE, ArmDot.of(ArmState.NONE, desk(null, RecPhase.IDLE), ME, false));
    }

    @Test void reservedAndIdleIsReady() {
        assertEquals(READY, ArmDot.of(new ArmState(POS, true, false), desk(null, RecPhase.IDLE), ME, false));
    }

    @Test void myPhases() {
        ArmState s = new ArmState(POS, true, false);
        assertEquals(COUNT_IN, ArmDot.of(s, desk(ME, RecPhase.COUNT_IN), ME, false));
        assertEquals(RECORDING, ArmDot.of(s, desk(ME, RecPhase.RECORDING), ME, false));
    }

    @Test void uploading() {
        ArmState s = new ArmState(POS, true, false);
        assertEquals(UPLOADING, ArmDot.of(s, desk(ME, RecPhase.UPLOADING), ME, false));
        assertEquals(UPLOADING, ArmDot.of(s, desk(null, RecPhase.IDLE), ME, true));
    }

    @Test void busyByOtherWaits() {
        assertEquals(WAITING, ArmDot.of(new ArmState(POS, true, true), desk(OTHER, RecPhase.RECORDING), ME, false));
    }

    @Test void onlyCountInFlashes() {
        assertTrue(ArmDot.lit(COUNT_IN, 0));
        assertFalse(ArmDot.lit(COUNT_IN, 250));
        assertTrue(ArmDot.lit(COUNT_IN, 500));
        assertTrue(ArmDot.lit(RECORDING, 250));
        assertFalse(ArmDot.lit(NONE, 0));
    }

    @Test void colors() {
        assertEquals(0xFF40C060, ArmDot.color(READY));
        assertEquals(0xFFE04040, ArmDot.color(COUNT_IN));
        assertEquals(0xFFE04040, ArmDot.color(RECORDING));
        assertEquals(0xFF909090, ArmDot.color(UPLOADING));
        assertEquals(0xFFE0C040, ArmDot.color(WAITING));
    }
}
