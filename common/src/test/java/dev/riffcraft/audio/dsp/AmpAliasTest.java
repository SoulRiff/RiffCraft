package dev.riffcraft.audio.dsp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 破音时的混叠（数字"毛刺"）：3100 Hz 正弦高增益，第 15 次谐波 46500 Hz 会折回 1500 Hz——那里本不该有能量。 */
class AmpAliasTest {
    static final float SR = 48000;

    static double goertzel(float[] b, int from, double hz) {
        double w = 2 * Math.PI * hz / SR, c = 2 * Math.cos(w), s1 = 0, s2 = 0;
        for (int i = from; i < b.length; i++) { double s = b[i] + c * s1 - s2; s2 = s1; s1 = s; }
        return Math.sqrt(s1 * s1 + s2 * s2 - c * s1 * s2);
    }

    @Test
    void aliasingIsLow() {
        for (AmpVoicing v : AmpVoicing.values()) {
            AmpSim a = new AmpSim(SR);
            a.setVoicing(v);
            a.setCabinets(0);                         // 不过箱体，看功放本身
            a.setParams(new float[]{0.9f, 0.5f, 0.5f, 0.5f, 0.5f, 0.6f});
            float[] b = new float[48000];
            for (int i = 0; i < b.length; i++) b[i] = (float) (0.3 * Math.sin(2 * Math.PI * 3100 * i / SR));
            for (int off = 0; off < b.length; off += 480) {
                float[] blk = java.util.Arrays.copyOfRange(b, off, off + 480);
                a.process(blk, 480);
                System.arraycopy(blk, 0, b, off, 480);
            }
            double fund = goertzel(b, 24000, 3100), alias = goertzel(b, 24000, 1500);
            double db = 20 * Math.log10(alias / fund);
            System.out.println(v + " alias at 1500 Hz: " + String.format("%.1f", db) + " dB");
            assertTrue(db < -45, v + " alias " + db + " dB");
        }
    }
}
