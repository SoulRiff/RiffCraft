package dev.riffcraft.jam.record;

import dev.riffcraft.jam.net.SongPayloads.LinkOp;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static dev.riffcraft.jam.record.ArmDot.State.*;
import static org.junit.jupiter.api.Assertions.*;

class ArmClientTest {
    @Test void startsOnlyOnPlayEdgeWhenReady() {
        assertTrue(ArmClient.shouldStartTake(false, true, READY));
        assertFalse(ArmClient.shouldStartTake(true, true, READY));
        assertFalse(ArmClient.shouldStartTake(false, true, WAITING));
        assertFalse(ArmClient.shouldStartTake(false, true, NONE));
        assertFalse(ArmClient.shouldStartTake(false, false, READY));
    }

    @Test void linkOps() {
        Optional<BlockPos> d = Optional.of(new BlockPos(1, 2, 3));
        assertEquals(LinkOp.HEARTBEAT, ArmClient.linkOp(Optional.empty(), d));
        assertEquals(LinkOp.HEARTBEAT, ArmClient.linkOp(d, d));
        assertEquals(LinkOp.DISCONNECT, ArmClient.linkOp(d, Optional.empty()));
        assertNull(ArmClient.linkOp(Optional.empty(), Optional.empty()));
    }
}
