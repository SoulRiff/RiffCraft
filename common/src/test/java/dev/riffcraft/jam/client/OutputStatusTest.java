package dev.riffcraft.jam.client;

import org.junit.jupiter.api.Test;

import static dev.riffcraft.jam.client.OutputStatus.State.*;
import static org.junit.jupiter.api.Assertions.*;

class OutputStatusTest {
    @Test void transitions() {
        OutputStatus s = new OutputStatus();
        assertEquals(OFF, s.state());
        s.failed("device busy");
        assertEquals(RETRYING, s.state());
        assertEquals("device busy", s.get().reason());
        s.opened();
        assertEquals(OK, s.state());
        assertEquals("", s.get().reason());
        s.stopped();
        assertEquals(OFF, s.state());
    }

    @Test void waitingForTheDevice() {
        OutputStatus s = new OutputStatus();
        s.waiting("render shared: AUDCLNT_E_DEVICE_IN_USE");
        assertEquals(WAITING, s.state());
        assertEquals("render shared: AUDCLNT_E_DEVICE_IN_USE", s.get().reason());
        assertEquals("gui.riffcraft.others_output.waiting", OutputStatus.key(WAITING));
        s.opened();
        assertEquals(OK, s.state());
        s.gaveUp("no ext");
        s.waiting("busy");
        assertEquals(GAVE_UP, s.state(), "waiting does not override giving up");
    }

    @Test void gaveUpIsStickyUntilReset() {
        OutputStatus s = new OutputStatus();
        s.gaveUp("no ext");
        s.opened();
        s.failed("x");
        s.stopped();   // 登出时线程停下：放弃状态保留
        assertEquals(GAVE_UP, s.state());
        assertEquals("no ext", s.get().reason());
        s.resetState();   // 换设备
        assertEquals(OFF, s.state());
    }

    @Test void giveUpNoticeOncePerSession() {
        OutputStatus s = new OutputStatus();
        assertFalse(s.takeGiveUpNotice(), "nothing to say while not given up");
        s.failed("busy");
        assertFalse(s.takeGiveUpNotice());
        s.gaveUp("no ext");
        assertTrue(s.takeGiveUpNotice());
        assertFalse(s.takeGiveUpNotice(), "only once");
        assertFalse(s.takeGiveUpNotice());
        s.resetSession();          // 下次登录
        s.gaveUp("no ext");
        assertTrue(s.takeGiveUpNotice(), "again in the next session");
    }

    @Test void langKeys() {
        assertEquals("gui.riffcraft.others_output.gave_up", OutputStatus.key(GAVE_UP));
        assertEquals("gui.riffcraft.others_output.ok", OutputStatus.key(OK));
    }

    @Test void deviceChangeDoesNotReArmTheNotice() {
        OutputStatus s = new OutputStatus();
        s.gaveUp("no ext");
        assertTrue(s.takeGiveUpNotice());
        s.resetState();            // 同一会话里换设备
        s.gaveUp("no ext");        // 又放弃
        assertEquals(GAVE_UP, s.state());
        assertFalse(s.takeGiveUpNotice(), "no second notice in the same session");
    }
}
