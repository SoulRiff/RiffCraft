package dev.riffcraft.audio.dsp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class Batch4DspTest {
    static final float SR = 48000;

    static float[] noise(int n) {
        java.util.Random r = new java.util.Random(1);
        float[] b = new float[n];
        for (int i = 0; i < n; i++) b[i] = (r.nextFloat() * 2 - 1) * 0.2f;
        return b;
    }

    static double band(float[] b, boolean high) {   // 粗略：差分能量 = 高频；一阶低通能量 = 低频
        double s = 0, lp = 0;
        for (int i = 1; i < b.length; i++) {
            if (high) { double d = b[i] - b[i - 1]; s += d * d; }
            else { lp += 0.02 * (b[i] - lp); s += lp * lp; }
        }
        return s;
    }

    @Test
    void sameOrOffIsBypass() {
        float[] in = noise(4800);
        PickupVoicer v = new PickupVoicer(SR);
        v.set(PickupVoice.HUMBUCKER, PickupVoice.HUMBUCKER);
        float[] a = in.clone();
        v.process(a, a.length);
        assertArrayEquals(in, a);
        v.set(null, PickupVoice.SINGLE);           // 设置为"关闭"
        float[] b = in.clone();
        v.process(b, b.length);
        assertArrayEquals(in, b);
    }

    @Test
    void singleToHumbuckerIsDarkerAndFatter() {
        float[] in = noise(48000);
        PickupVoicer v = new PickupVoicer(SR);
        v.set(PickupVoice.SINGLE, PickupVoice.HUMBUCKER);
        float[] o = in.clone();
        v.process(o, o.length);
        double hiRatio = band(o, true) / band(in, true), loRatio = band(o, false) / band(in, false);
        assertTrue(hiRatio < loRatio, "hi " + hiRatio + " lo " + loRatio);
        for (float x : o) assertTrue(Float.isFinite(x));
    }

    @Test
    void byIdRoundTrip() {
        for (PickupVoice p : PickupVoice.values()) assertEquals(p, PickupVoice.byId(p.id()));
        assertNull(PickupVoice.byId("off"));
        assertNull(PickupVoice.byId("nonsense"));
    }

    @Test
    void thickDiffersAndHasReverbTail() {
        float[] in = new float[49152];
        for (int i = 0; i < 4800; i++) in[i] = (float) (0.3 * Math.sin(2 * Math.PI * 110 * i / SR));
        float[][] o = new float[2][];
        AmpVoicing[] vs = {AmpVoicing.BRIT, AmpVoicing.THICK};
        for (int k = 0; k < 2; k++) {
            AmpSim a = new AmpSim(SR);
            a.setVoicing(vs[k]);
            a.setCabinets(1);
            a.setParams(new float[]{0.6f, 0.5f, 0.5f, 0.5f, 0.6f, 0.5f});
            o[k] = in.clone();
            for (int off = 0; off < o[k].length; off += 512) {
                float[] blk = java.util.Arrays.copyOfRange(o[k], off, off + 512);
                a.process(blk, 512);
                System.arraycopy(blk, 0, o[k], off, 512);
            }
        }
        double tailBrit = 0, tailThick = 0;
        for (int i = 9600; i < 19200; i++) { tailBrit += o[0][i] * o[0][i]; tailThick += o[1][i] * o[1][i]; }
        assertTrue(tailThick > tailBrit * 10 + 1e-6, "tail " + tailThick + " vs " + tailBrit);
    }
}
