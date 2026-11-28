package dev.riffcraft.audio.dsp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class Batch2DspTest {
    static final float SR = 48000;

    static float[] saw(float hz, float amp, int n) {
        float[] b = new float[n];
        for (int i = 0; i < n; i++) b[i] = amp * (2 * ((i * hz / SR) % 1f) - 1);
        return b;
    }

    static float peak(float[] b, int from) {
        float m = 0;
        for (int i = from; i < b.length; i++) m = Math.max(m, Math.abs(b[i]));
        return m;
    }

    @Test
    void phaserChangesSignalAndStaysBounded() {
        Phaser p = new Phaser(SR);
        p.setParams(new float[]{0.6f, 0.8f, 0.9f});
        float[] in = saw(220, 0.8f, 48000), out = in.clone();
        for (int i = 0; i < out.length; i += 512) {
            float[] blk = java.util.Arrays.copyOfRange(out, i, Math.min(out.length, i + 512));
            p.process(blk, blk.length);
            System.arraycopy(blk, 0, out, i, blk.length);
        }
        double diff = 0;
        for (int i = 0; i < in.length; i++) {
            assertTrue(Float.isFinite(out[i]));
            diff += Math.abs(out[i] - in[i]);
        }
        assertTrue(diff > 100, "diff " + diff);
        assertTrue(peak(out, 0) < 2.0f);
    }

    @Test
    void autoWahOpensWithLevel() {
        AutoWah quiet = new AutoWah(SR), loud = new AutoWah(SR);
        float[] p = {0.7f, 0.5f, 1f};
        quiet.setParams(p);
        loud.setParams(p);
        float[] a = saw(110, 0.02f, 9600), b = saw(110, 0.8f, 9600);
        quiet.process(a, a.length);
        loud.process(b, b.length);
        assertTrue(loud.centerHz() > quiet.centerHz() + 500, quiet.centerHz() + " vs " + loud.centerHz());
        assertTrue(quiet.centerHz() >= 300 && loud.centerHz() <= 2600);
        for (float v : b) assertTrue(Float.isFinite(v));
        assertTrue(peak(b, 0) < 2.5f);
    }

    @Test
    void autoWahDryWhenMixZero() {
        AutoWah w = new AutoWah(SR);
        w.setParams(new float[]{0.7f, 0.5f, 0f});
        float[] in = saw(110, 0.5f, 4800), out = in.clone();
        w.process(out, out.length);
        assertArrayEquals(in, out);
    }

    @Test
    void chimeVoicingDiffers() {
        float[] in = saw(110, 0.5f, 9600);
        float[][] outs = new float[3][];
        AmpVoicing[] vs = {AmpVoicing.BRIT, AmpVoicing.CLEAN_US, AmpVoicing.CHIME};
        for (int k = 0; k < 3; k++) {
            AmpSim a = new AmpSim(SR);
            a.setVoicing(vs[k]);
            a.setCabinets(1);
            a.setParams(new float[]{0.6f, 0.5f, 0.5f, 0.6f, 0.3f, 0.5f});
            outs[k] = in.clone();
            a.process(outs[k], outs[k].length);
        }
        for (int k = 0; k < 2; k++) {
            double d = 0;
            for (int i = 0; i < in.length; i++) d += Math.abs(outs[2][i] - outs[k][i]);
            assertTrue(d > 10, vs[k] + " " + d);
        }
    }

    @Test
    void chimeCutDarkens() {   // Cut 越大越暗：高频能量减小
        float[] lo = run(0f), hi = run(1f);
        assertTrue(hf(hi) < hf(lo) * 0.8, hf(hi) + " vs " + hf(lo));
    }

    private static float[] run(float cut) {
        AmpSim a = new AmpSim(SR);
        a.setVoicing(AmpVoicing.CHIME);
        a.setCabinets(1);
        a.setParams(new float[]{0.5f, 0.5f, 0.5f, 0.6f, cut, 0.5f});
        float[] b = saw(220, 0.4f, 9600);
        a.process(b, b.length);
        return b;
    }

    private static double hf(float[] b) {   // 一阶差分能量 ≈ 高频含量
        double s = 0;
        for (int i = 4800; i < b.length; i++) s += (b[i] - b[i - 1]) * (b[i] - b[i - 1]);
        return s;
    }
}
