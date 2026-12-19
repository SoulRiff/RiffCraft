package dev.riffcraft.jam.song;

import dev.riffcraft.jam.song.SongService.DeskKey;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DeskLinksTest {
    static final DeskKey A = new DeskKey("minecraft:overworld", new BlockPos(0, 64, 0));
    static final DeskKey B = new DeskKey("minecraft:overworld", new BlockPos(10, 64, 0));
    static final UUID P1 = new UUID(0, 1), P2 = new UUID(0, 2);

    long now = 1000;
    final DeskLinks links = new DeskLinks(() -> now);

    @Test
    void reserveRequiresLink() {
        assertEquals("not linked", links.reserve(P1, A, 0, 8));
        links.link(P1, B);
        assertEquals("not linked", links.reserve(P1, A, 0, 8), "linked to another desk");
        links.link(P1, A);
        assertNull(links.reserve(P1, A, 0, 8));
    }

    @Test
    void linkExpiresAfterFiveSeconds() {
        links.link(P1, A);
        now += 4999;
        assertEquals(A, links.linked(P1).orElseThrow());
        now += 2;   // 距心跳 5001
        assertTrue(links.linked(P1).isEmpty());
        assertEquals("not linked", links.reserve(P1, A, 0, 8));
    }

    @Test
    void oneReservationPerPlayer() {
        links.link(P1, A);
        assertNull(links.reserve(P1, A, 0, 8));
        links.link(P1, B);
        assertEquals("reserved elsewhere", links.reserve(P1, B, 0, 8));
        assertEquals(A, links.reservation(P1).orElseThrow());
        links.cancel(P1);
        assertNull(links.reserve(P1, B, 0, 8));
    }

    @Test
    void trackLimitCountsReservations() {
        links.link(P1, A);
        links.link(P2, A);
        assertNull(links.reserve(P1, A, 1, 2));
        assertEquals(1, links.reservedCount(A));
        assertEquals("track limit", links.reserve(P2, A, 1, 2));
        assertEquals(1, links.reservedCount(A));
    }

    @Test
    void firstLinkReported() {
        assertTrue(links.link(P1, A));
        assertFalse(links.link(P1, A));
        links.forget(P1);
        assertFalse(links.link(P1, A));
    }

    @Test
    void forgetAndDeskRemovedClearEverything() {
        links.link(P1, A);
        links.link(P2, A);
        links.reserve(P1, A, 0, 8);
        links.reserve(P2, A, 0, 8);
        links.forget(P1);
        assertTrue(links.linked(P1).isEmpty());
        assertTrue(links.reservation(P1).isEmpty());
        links.deskRemoved(A);
        assertTrue(links.linked(P2).isEmpty());
        assertEquals(0, links.reservedCount(A));
    }
}
