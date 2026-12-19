package dev.riffcraft.client.screen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 向导里拔掉声卡：给提示；插回去每 2 秒重开一次；设备没回来不重开（不悄悄换成默认设备）。 */
class WizardEngineWatchTest {
    @Test
    void unplugShowsAlert() {
        assertEquals(WizardEngineWatch.ALERT, WizardEngineWatch.alert(true, false, "gui.riffcraft.device_disconnected"));
        assertEquals(WizardEngineWatch.ALERT, WizardEngineWatch.alert(true, true, "gui.riffcraft.device_disconnected"));
        assertEquals("IllegalStateException: boom", WizardEngineWatch.alert(true, false, "IllegalStateException: boom"));
        assertNull(WizardEngineWatch.alert(true, true, "OK"));
        assertNull(WizardEngineWatch.alert(true, false, ""));
        assertNull(WizardEngineWatch.alert(false, false, "gui.riffcraft.device_disconnected"));   // 弹奏中的引擎不归向导管
    }

    @Test
    void replugRestartsEveryTwoSeconds() {
        WizardEngineWatch w = new WizardEngineWatch();
        assertFalse(w.shouldRestart(true, false, false, 0));       // 设备还没回来
        assertTrue(w.shouldRestart(true, false, true, 100));       // 插回去了
        assertFalse(w.shouldRestart(true, false, true, 1500));     // 2 秒内不重复
        assertTrue(w.shouldRestart(true, false, true, 2100));
        assertFalse(w.shouldRestart(true, true, true, 9000));      // 在跑就不动
        assertFalse(w.shouldRestart(false, false, true, 9000));    // 不是自己开的
    }

    @Test
    void deviceCheckIsThrottled() {
        WizardEngineWatch w = new WizardEngineWatch();
        assertTrue(w.dueForCheck(0));
        assertFalse(w.dueForCheck(1000));
        assertTrue(w.dueForCheck(2000));
    }
}
