package dev.riffcraft.client.screen;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 录音台的输入状态：有输入设备就算有输入（不检测吉他信号）；能录还要在弹奏状态。 */
class InputStatusTest {
    @Test
    void deviceIsEnoughWithoutGuitarSignal() {
        // 没在弹、引擎没跑（预热）：只要设备在，灯就是亮的
        InputStatus s = InputStatus.of(false, "", true, false);
        assertTrue(s.device());
        assertFalse(s.connected());
        assertEquals(InputStatus.PLAY_HINT, s.hintKey());
        assertEquals("gui.riffcraft.desk.play_hint", InputStatus.PLAY_HINT);
        assertEquals(InputStatus.CONNECTED, InputStatus.of(false, "", true, true));
    }

    @Test
    void recordDisabledWithoutDevice() {
        for (InputStatus s : new InputStatus[]{InputStatus.of(false, "", false, true), InputStatus.of(false, "OK", false, false),
                InputStatus.of(true, "gui.riffcraft.device_disconnected", true, true), InputStatus.of(true, null, true, true)}) {
            assertFalse(s.device(), s.toString());
            assertFalse(s.connected(), s.toString());
            assertEquals(InputStatus.HINT, s.hintKey());
        }
        assertEquals("gui.riffcraft.desk.input_hint", InputStatus.HINT);
        InputStatus ok = InputStatus.of(true, "OK", false, true);   // 引擎在跑就以引擎为准
        assertTrue(ok.connected());
        assertNull(ok.hintKey());
    }

    @Test
    void deviceAvailability() {
        assertFalse(InputStatus.deviceAvailable(List.of(), ""));
        assertFalse(InputStatus.deviceAvailable(null, ""));
        assertTrue(InputStatus.deviceAvailable(List.of("Line (Ampero II Stomp)"), ""));
        assertTrue(InputStatus.deviceAvailable(List.of("Line (Ampero II Stomp)"), "Line (Ampero II Stomp)"));
        assertFalse(InputStatus.deviceAvailable(List.of("Microphone (Realtek)"), "Line (Ampero II Stomp)"));
    }
}
