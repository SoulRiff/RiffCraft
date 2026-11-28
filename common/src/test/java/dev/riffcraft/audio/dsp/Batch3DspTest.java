package dev.riffcraft.audio.dsp;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class Batch3DspTest {
    static final float SR = 48000;

    static float[] sine(float hz, float amp, int n) {
        float[] b = new float[n];
        for (int i = 0; i < n; i++) b[i] = (float) (amp * Math.sin(2 * Math.PI * hz * i / SR));
        return b;
    }

    static float[] run(Effect e, float[] p, float[] in) {
        e.setParams(p);
        float[] b = in.clone();
        e.process(b, b.length);
        return b;
    }

    static double hf(float[] b) {
        double s = 0;
        for (int i = b.length / 2; i < b.length; i++) s += (b[i] - b[i - 1]) * (b[i] - b[i - 1]);
        return s;
    }

    static double rms(float[] b, int from, int to) {
        double s = 0;
        for (int i = from; i < to; i++) s += b[i] * b[i];
        return Math.sqrt(s / (to - from));
    }

    static float peak(float[] b) {
        float m = 0;
        for (float v : b) { assertTrue(Float.isFinite(v)); m = Math.max(m, Math.abs(v)); }
        return m;
    }

    /** 波峰因数（峰值/有效值）：越接近 1 越"方"，失真越重。 */
    static double crest(float[] b) {
        int h = b.length / 2;
        float m = 0;
        for (int i = h; i < b.length; i++) m = Math.max(m, Math.abs(b[i]));
        return m / rms(b, h, b.length);
    }

    @Test
    void ratMoreDistMoreHarmonicsAndFilterDarkens() {
        float[] in = sine(196, 0.3f, 24000);
        float[] lo = run(new RatDist(SR), new float[]{0.1f, 0.2f, 0.5f}, in);
        float[] hi = run(new RatDist(SR), new float[]{0.9f, 0.2f, 0.5f}, in);
        assertTrue(crest(hi) < crest(lo), crest(hi) + " vs " + crest(lo));
        float[] dark = run(new RatDist(SR), new float[]{0.9f, 0.9f, 0.5f}, in);
        assertTrue(hf(dark) < hf(hi) * 0.5);
        assertTrue(peak(hi) < 1.5f);
    }

    @Test
    void fuzzSaturatesAndToneMatters() {
        float[] in = sine(147, 0.2f, 24000);
        float[] f = run(new MuffFuzz(SR), new float[]{1f, 0.5f, 0.5f}, in);
        float[] mild = run(new MuffFuzz(SR), new float[]{0.05f, 0.5f, 0.5f}, in);
        assertTrue(crest(f) < crest(mild), "crest " + crest(f) + " vs " + crest(mild));
        float[] bright = run(new MuffFuzz(SR), new float[]{1f, 1f, 0.5f}, in);
        float[] dark = run(new MuffFuzz(SR), new float[]{1f, 0f, 0.5f}, in);
        assertTrue(hf(bright) > hf(dark) * 2);
        assertTrue(peak(f) < 1.5f);
    }

    @Test
    void gateMutesQuietPassesLoudAndCloses() {
        PedalGate g = new PedalGate(SR);
        float[] p = {0.4f, 0.2f, 1f};             // range 1 = 完全关
        float[] quiet = run(g, p, sine(200, 0.002f, 9600));
        assertTrue(rms(quiet, 4800, 9600) < 0.0002, "quiet " + rms(quiet, 4800, 9600));
        g.reset();
        float[] loud = run(g, p, sine(200, 0.3f, 9600));
        assertTrue(rms(loud, 4800, 9600) > 0.3 / Math.sqrt(2) * 0.9);
        // 大信号后接静音尾巴（小噪声）：decay 之后关门
        float[] tail = new float[48000];
        for (int i = 0; i < tail.length; i++) tail[i] = (float) (0.001 * Math.sin(i * 0.3));
        g.process(tail, tail.length);
        assertTrue(rms(tail, 36000, 48000) < 0.0001);
    }

    @Test
    void gateRangeHalf() {
        PedalGate g = new PedalGate(SR);
        float[] q = run(g, new float[]{0.4f, 0.2f, 0.5f}, sine(200, 0.002f, 19200));
        double r = rms(q, 9600, 19200) / (0.002 / Math.sqrt(2));
        assertEquals(0.5, r, 0.08);
    }

    /** 谐波失真比例：总能量里不属于基波的部分（Goertzel 取基波，不过箱体）。 */
    static double thd(float[] b, double hz) {
        int from = b.length / 2;
        double w = 2 * Math.PI * hz / SR, c = 2 * Math.cos(w), s1 = 0, s2 = 0, tot = 0;
        for (int i = from; i < b.length; i++) { double s = b[i] + c * s1 - s2; s2 = s1; s1 = s; tot += b[i] * b[i]; }
        int n = b.length - from;
        double fund = 2 * (s1 * s1 + s2 * s2 - c * s1 * s2) / n;      // 基波功率 × n/2 → 换算成能量
        return 1 - Math.min(1, fund / tot);
    }

    @Test
    void highGainMoreSaturatedThanBrit() {
        float[] in = sine(110, 0.05f, 24000);
        AmpVoicing[] vs = {AmpVoicing.BRIT, AmpVoicing.HIGH_GAIN};
        double[] d = new double[2];
        for (int k = 0; k < 2; k++) {
            AmpSim a = new AmpSim(SR);
            a.setVoicing(vs[k]);
            a.setCabinets(0);
            a.setParams(new float[]{0.6f, 0.5f, 0.5f, 0.5f, 0.5f, 0.5f});
            float[] o = in.clone();
            a.process(o, o.length);
            peak(o);
            d[k] = thd(o, 110);
        }
        System.out.println("THD BRIT " + d[0] + " HG " + d[1]);
        assertTrue(d[1] > d[0], "THD HG " + d[1] + " vs BRIT " + d[0]);
    }
}
