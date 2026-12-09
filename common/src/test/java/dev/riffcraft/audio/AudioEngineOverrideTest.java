package dev.riffcraft.audio;

import dev.riffcraft.test.EventRing;
import dev.riffcraft.test.SyntheticClickBackend;
import dev.riffcraft.test.TestConfig;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 测试钩子的合成后端：不管设置里选的是哪个后端、哪个输入设备（比如 Windows 上的虚拟摄像头麦克风），都由它代替采集。 */
class AudioEngineOverrideTest {
    @ParameterizedTest
    @ValueSource(strings = {"auto", "wasapi", "coreaudio", "openal", "javasound"})
    void syntheticOverrideWinsOnEveryBackendChoice(String backend) throws Exception {
        EventRing tx = new EventRing(64, 3);
        AudioEngine e = new AudioEngine();
        e.setBackendOverride(() -> new SyntheticClickBackend(TestConfig.parse(Map.of("role", "sender", "clickHz", "20")::get), tx));
        e.start("Microphone (iVCam)", "", backend, 0, 128, 1, 1, -100);
        try {
            long until = System.nanoTime() + 3_000_000_000L;
            while (!"OK".equals(e.status()) && System.nanoTime() < until) Thread.sleep(10);
            assertEquals("OK", e.status());
            assertEquals("Synthetic (test)", e.backendName());
            Thread.sleep(200);
            long[] ev = new long[6];
            assertTrue(tx.poll(ev), "clicks reach the chain");
        } finally {
            e.stop();
        }
    }
}
