package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.TransportLights.Light;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 录音台走带键的亮法：空闲 REC 是暗的；录音中亮并按同步时钟呼吸；预备拍跟着拍子闪；上传中半亮；PLAY 只在放的时候亮。 */
class TransportLightsTest {
    @Test
    void idleRecIsDarkAndPlayFollowsPlaying() {
        TransportLights a = TransportLights.of(RecPhase.IDLE, false, false, true, 10_000, -1);
        assertEquals(Light.OFF, a.rec());
        assertEquals(Light.OFF, a.play());
        assertEquals(0f, a.recGlow());
        assertEquals(Light.ON, TransportLights.of(RecPhase.IDLE, false, true, true, 10_000, -1).play());
    }

    @Test
    void recordingIsLitAndPulsesOnTheClock() {
        TransportLights a = TransportLights.of(RecPhase.RECORDING, false, true, true, 10_000, 10_000);
        TransportLights b = TransportLights.of(RecPhase.RECORDING, false, true, true, 10_500, 10_000);
        assertEquals(Light.ON, a.rec());
        assertEquals(Light.ON, b.rec());
        assertTrue(a.recGlow() > 0.9f, "pulse starts bright");
        assertTrue(b.recGlow() < 0.3f && b.recGlow() > 0f, "half a period later it is dim but not off");
        TransportLights c = TransportLights.of(RecPhase.RECORDING, false, true, true, 11_000, 10_000);
        assertEquals(a.recGlow(), c.recGlow(), 1e-4f, "one second period");
        assertEquals(1f, TransportLights.of(RecPhase.RECORDING, false, true, false, 0, 10_000).recGlow(), "no clock: steady");
    }

    @Test
    void countInBlinksWithTheBeatAndUploadIsHalfLit() {
        assertEquals(Light.ON, TransportLights.of(RecPhase.COUNT_IN, true, true, true, 0, 0).rec());
        assertEquals(Light.DIM, TransportLights.of(RecPhase.COUNT_IN, false, true, true, 0, 0).rec());
        assertEquals(Light.DIM, TransportLights.of(RecPhase.UPLOADING, false, true, true, 0, 0).rec());
    }
}
