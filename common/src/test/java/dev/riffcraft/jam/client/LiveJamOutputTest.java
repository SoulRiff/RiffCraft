package dev.riffcraft.jam.client;

import org.junit.jupiter.api.Test;

import static dev.riffcraft.jam.client.LiveJam.OutputAction.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveJamOutputTest {
    @Test void startsOnlyInSessionWithLevelAndHearOthers() {
        assertEquals(START, LiveJam.outputAction(true, true, true, false));
        assertEquals(NONE, LiveJam.outputAction(true, true, true, true));
        assertEquals(NONE, LiveJam.outputAction(true, true, false, false), "hear-others off: don't open");
        assertEquals(NONE, LiveJam.outputAction(true, true, false, true), "hear-others off: keep open (gain 0)");
    }

    @Test void forcedTickAfterLogoutDoesNotReopen() {
        // Minecraft.disconnect 在清空世界前还会跑一次 tick：此时 session 已是 false、level 仍在
        assertEquals(NONE, LiveJam.outputAction(false, true, true, false));
        assertEquals(STOP, LiveJam.outputAction(false, true, true, true));
    }

    @Test void stopsWhenLevelGone() {
        assertEquals(STOP, LiveJam.outputAction(true, false, true, true));
        assertEquals(NONE, LiveJam.outputAction(true, false, true, false));
        assertEquals(NONE, LiveJam.outputAction(false, false, true, false));
    }

    @Test void retryBackoffDoublesAndCaps() {
        long s = 1_000_000_000L;
        assertEquals(5 * s, RemoteMixOutput.backoffNanos(1));
        assertEquals(10 * s, RemoteMixOutput.backoffNanos(2));
        assertEquals(20 * s, RemoteMixOutput.backoffNanos(3));
        assertEquals(40 * s, RemoteMixOutput.backoffNanos(4));
        assertEquals(60 * s, RemoteMixOutput.backoffNanos(5));
        assertEquals(60 * s, RemoteMixOutput.backoffNanos(50));
    }
}
