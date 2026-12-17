package dev.riffcraft.client.screen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 录音台的吉他输入状态灯：只看引擎是不是真在采集，并且状态是 OK。 */
class InputStatusTest {
    @Test
    void recordDisabledWithoutInput() {
        for (InputStatus s : new InputStatus[]{InputStatus.of(false, ""), InputStatus.of(true, "gui.riffcraft.device_disconnected"),
                InputStatus.of(false, "OK"), InputStatus.of(true, null)}) {
            assertFalse(s.connected(), s.toString());
            assertEquals(InputStatus.HINT, s.hintKey());
        }
        assertEquals("gui.riffcraft.desk.input_hint", InputStatus.HINT);
        InputStatus ok = InputStatus.of(true, "OK");
        assertTrue(ok.connected());
        assertNull(ok.hintKey());
    }
}
