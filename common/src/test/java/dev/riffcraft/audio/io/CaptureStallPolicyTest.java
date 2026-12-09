package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static dev.riffcraft.audio.io.CaptureStallPolicy.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class CaptureStallPolicyTest {
    @Test
    void resumedStallReopensWithoutSpendingFreshRetry() {
        CaptureStallPolicy p = new CaptureStallPolicy();
        assertEquals(REOPEN, p.onStall(true));
        assertEquals(REOPEN, p.onStall(false));   // reopened capture stalled: one more fresh retry
        assertEquals(GIVE_UP, p.onStall(false));
    }

    @Test
    void freshStallRetriesOnceThenGivesUp() {
        CaptureStallPolicy p = new CaptureStallPolicy();
        assertEquals(REOPEN, p.onStall(false));
        assertEquals(GIVE_UP, p.onStall(false));
    }

    @Test
    void thirtySecondsOfGoodBlocksRestoresTheFreshRetry() {
        long s = 1_000_000_000L;
        CaptureStallPolicy p = new CaptureStallPolicy();
        assertEquals(REOPEN, p.onStall(false));
        for (long t = 0; t <= 29 * s; t += s) p.onGoodBlock(t);
        assertEquals(GIVE_UP, p.onStall(false));      // 29 s 不够

        CaptureStallPolicy q = new CaptureStallPolicy();
        assertEquals(REOPEN, q.onStall(false));
        for (long t = 100 * s; t <= 130 * s; t += s) q.onGoodBlock(t);
        assertEquals(REOPEN, q.onStall(false));       // 稳定跑了 30 s：又有一次重试
        q.onGoodBlock(131 * s);
        assertEquals(GIVE_UP, q.onStall(false));      // 计时从上一次卡住重新开始
    }

    @Test
    void describeHasTheFieldsWeAskUsersToSend() {
        String s = CaptureStallPolicy.describe("mic", 12, 34, true, 567);
        assertTrue(s.contains("device='mic'") && s.contains("ALC_CAPTURE_SAMPLES=12") && s.contains("blocksRead=34")
                && s.contains("resumedFromPark=true") && s.contains("sinceStartMs=567"), s);
    }

    @Test
    void peakLogEmitsPerSecondForThreeSecondsThenPerMinute() {
        long s = 1_000_000_000L;
        InputPeakLog l = new InputPeakLog(0);
        assertNull(l.onBlock(0.1f, s / 2));
        assertEquals("Input peak t=1s: 0.2000", l.onBlock(0.2f, s));
        assertNull(l.onBlock(0.5f, s + 1));
        assertEquals("Input peak t=2s: 0.5000", l.onBlock(0f, 2 * s));
        assertEquals("Input peak t=3s: 0.0000", l.onBlock(0f, 3 * s));
        assertNull(l.onBlock(0.3f, 30 * s));
        assertEquals("Input peak t=60s: 0.3000", l.onBlock(0f, 60 * s));
        assertNull(l.onBlock(0f, 100 * s));
        assertEquals("Input peak t=120s: 0.0000", l.onBlock(0f, 120 * s));
    }
}
