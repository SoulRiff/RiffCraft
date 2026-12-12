package dev.riffcraft.jam.client;

import org.junit.jupiter.api.Test;

import static dev.riffcraft.jam.client.LiveJam.OutputAction.*;
import static org.junit.jupiter.api.Assertions.*;

class LiveJamOutputTest {
    private static final long S = 1_000_000_000L;
    private static final long IDLE = LiveJam.OUTPUT_IDLE_CLOSE_NANOS;

    @Test void startsOnlyInSessionWithLevelHearOthersAndASource() {
        assertEquals(START, LiveJam.outputAction(true, true, true, false, true, 0));
        assertEquals(NONE, LiveJam.outputAction(true, true, true, true, true, 0));
        assertEquals(NONE, LiveJam.outputAction(true, true, false, false, true, 0), "hear-others off: don't open");
        assertEquals(NONE, LiveJam.outputAction(true, true, false, true, true, 0), "hear-others off: keep open (gain 0)");
    }

    @Test void forcedTickAfterLogoutDoesNotReopen() {
        // Minecraft.disconnect 在清空世界前还会跑一次 tick：此时 session 已是 false、level 仍在
        assertEquals(NONE, LiveJam.outputAction(false, true, true, false, true, 0));
        assertEquals(STOP, LiveJam.outputAction(false, true, true, true, true, 0));
    }

    @Test void stopsWhenLevelGone() {
        assertEquals(STOP, LiveJam.outputAction(true, false, true, true, true, 0));
        assertEquals(NONE, LiveJam.outputAction(true, false, true, false, true, 0));
        assertEquals(NONE, LiveJam.outputAction(false, false, true, false, true, 0));
    }

    @Test void opensLazilyOnlyWhenTheBusHasASource() {
        assertEquals(NONE, LiveJam.outputAction(true, true, true, false, false, 0), "nobody playing: no device");
        assertEquals(NONE, LiveJam.outputAction(true, true, true, false, false, 10 * IDLE));
        assertEquals(START, LiveJam.outputAction(true, true, true, false, true, 0), "first remote voice / addon source");
    }

    @Test void closesAboutThirtySecondsAfterTheBusEmpties() {
        assertEquals(30 * S, IDLE);
        assertEquals(NONE, LiveJam.outputAction(true, true, true, true, false, IDLE - 1), "short gaps keep the device");
        assertEquals(STOP, LiveJam.outputAction(true, true, true, true, false, IDLE));
        assertEquals(STOP, LiveJam.outputAction(true, true, false, true, false, IDLE), "hear-others off and idle: close too");
        assertEquals(NONE, LiveJam.outputAction(true, true, true, true, true, 10 * IDLE), "a source is back: keep");
    }

    @Test void idleClockStartsWhenTheBusEmptiesAndResetsOnASource() {
        LiveJam.IdleClock c = new LiveJam.IdleClock();
        assertEquals(0, c.update(false, 5 * S), "first empty tick starts the clock");
        assertEquals(7 * S, c.update(false, 12 * S));
        assertEquals(0, c.update(true, 13 * S));
        assertEquals(0, c.update(false, 14 * S));
        assertEquals(S, c.update(false, 15 * S));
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

    /** 录音台面板开着时预热远程输出（不放东西）：关了"听见其他玩家"、总线空着也开；开着就不因空闲而关。 */
    @Test void warmKeepsRemoteOutputOpen() {
        assertEquals(START, LiveJam.outputAction(true, true, false, false, false, 0, true));
        assertEquals(NONE, LiveJam.outputAction(true, true, false, true, false, LiveJam.OUTPUT_IDLE_CLOSE_NANOS * 2, true));
        assertEquals(STOP, LiveJam.outputAction(false, true, false, true, false, 0, true), "logout still closes");
        assertEquals(NONE, LiveJam.outputAction(true, true, false, false, false, 0, false));
        // 面板关了：总线上没别的声源就立刻关；有（附近有人在弹 / 在录音）就留着
        assertTrue(LiveJam.closeWhenUnwarmed(true, false, false));
        assertFalse(LiveJam.closeWhenUnwarmed(true, true, false));
        assertFalse(LiveJam.closeWhenUnwarmed(false, false, false));
        assertFalse(LiveJam.closeWhenUnwarmed(true, false, true), "a record is pending: keep the warmed device");
    }
}
