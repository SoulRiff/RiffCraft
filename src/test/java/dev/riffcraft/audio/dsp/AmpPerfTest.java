package dev.riffcraft.audio.dsp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 过采样后的开销：处理 10 秒音频要远快于 10 秒（游戏里还有渲染要跑）。 */
class AmpPerfTest {
    @Test
    void realtimeWithMargin() {
        AmpSim a = new AmpSim(48000);
        a.setCabinets(1);
        float[] blk = new float[128];
        for (int r = 0; r < 2000; r++) {          // 预热 JIT
            for (int i = 0; i < 128; i++) blk[i] = (float) Math.sin(i * 0.1) * 0.3f;
            a.process(blk, 128);
        }
        long t0 = System.nanoTime();
        int blocks = 48000 * 10 / 128;
        for (int r = 0; r < blocks; r++) {
            for (int i = 0; i < 128; i++) blk[i] = (float) Math.sin(i * 0.1) * 0.3f;
            a.process(blk, 128);
        }
        double ms = (System.nanoTime() - t0) / 1e6;
        System.out.println("AmpSim 10 s of audio: " + String.format("%.0f", ms) + " ms (" + String.format("%.1f", ms / 100) + "% of real time)");
        assertTrue(ms < 1500, ms + " ms");         // < 15% of one core
    }
}
