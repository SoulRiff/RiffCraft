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

    @Test void hearsDeskUnattenuatedOnlyForTheLinkedArmedDesk() {
        BlockPos desk = new BlockPos(1, 2, 3), other = new BlockPos(9, 9, 9);
        var armed = new dev.riffcraft.jam.net.SongPayloads.ArmState(desk, true, false);
        Optional<BlockPos> linked = Optional.of(desk);
        assertTrue(ArmClient.unattenuatedAt(desk, linked, armed, READY));
        assertTrue(ArmClient.unattenuatedAt(desk, linked, armed, COUNT_IN));
        assertTrue(ArmClient.unattenuatedAt(desk, linked, armed, RECORDING));
        assertFalse(ArmClient.unattenuatedAt(desk, linked, armed, WAITING), "someone else is recording");
        assertFalse(ArmClient.unattenuatedAt(desk, linked, armed, UPLOADING));
        assertFalse(ArmClient.unattenuatedAt(desk, linked, armed, NONE));
        assertFalse(ArmClient.unattenuatedAt(other, linked, armed, READY), "a different desk");
        assertFalse(ArmClient.unattenuatedAt(desk, Optional.empty(), armed, READY), "guitar not wired to it");
        assertFalse(ArmClient.unattenuatedAt(desk, Optional.of(other), armed, READY));
        assertFalse(ArmClient.unattenuatedAt(desk, linked, new dev.riffcraft.jam.net.SongPayloads.ArmState(other, true, false), READY),
                "armed on another desk");
        assertFalse(ArmClient.unattenuatedAt(desk, linked, dev.riffcraft.jam.net.SongPayloads.ArmState.NONE, READY));
    }
}
