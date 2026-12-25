package dev.riffcraft.audio.dsp;

import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/** 电路仿真的准确性（和手算理论值比）与稳定性（乱拧旋钮、超大输入都不能出 NaN 或爆音）。 */
class CircuitDspTest {
    static final float SR = 48000;

    static double gain(Effect e, double hz) {
        float[] b = new float[1];
        return Circuit.gainDb(x -> { b[0] = (float) x; e.process(b, 1); return b[0]; }, SR, hz);
    }

    @Test
    void rcLowPassMatchesTheory() {
        Circuit c = new Circuit(192000).r(1, 2, 1e3).c(2, 0, .22e-6).build(2);     // 723.4 Hz
        assertEquals(-3.01, Circuit.gainDb(c::process, 192000, 723.4), .05);
        c.reset();
        assertEquals(-20.1, Circuit.gainDb(c::process, 192000, 7234), .3);
    }

    /** 绿色过载削波级：增益 = |1 + Zf/Zg|，Zg = 4.7k + 47n。 */
    @Test
    void overdriveClipperGainMatchesTheory() {
        double rf = 51e3;
        Circuit c = new Circuit(192000).op(1, 2, 3).r(2, 4, 4.7e3).c(4, 0, 47e-9).r(2, 3, rf).build(3);
        for (double hz : new double[]{100, 720, 3000}) {
            c.reset();
            double x = -1 / (2 * Math.PI * hz * 47e-9), d = 4.7e3 * 4.7e3 + x * x;
            double want = 20 * Math.log10(Math.hypot(1 + rf * 4.7e3 / d, -rf * x / d));
            assertEquals(want, Circuit.gainDb(c::process, 192000, hz), .1, hz + " Hz");
        }
    }

    /** 二极管对地削波：大信号被钳在约 0.6 V，正负对称。 */
    @Test
    void diodeClampsNearSixTenthsVolt() {
        Circuit c = new Circuit(192000).r(1, 2, 2.2e3).c(2, 0, 10e-9).diodes(2, 0, Pots.IS, Pots.NVT, Pots.IS, Pots.NVT).build(2);
        double max = 0, min = 0;
        for (int i = 0; i < 19200; i++) {
            double y = c.process(4 * Math.sin(2 * Math.PI * 200 * i / 192000));
            max = Math.max(max, y);
            min = Math.min(min, y);
        }
        assertEquals(.6, max, .06);
        assertEquals(-max, min, .005);
    }

    /** 音色旋钮互相牵动（无源网络）：把低音和高音都拧小，中频相对就"鼓"出来。 */
    @Test
    void toneStackScoopsMidsAndMidKnobFillsThem() {
        for (AmpVoicing v : new AmpVoicing[]{AmpVoicing.BRIT, AmpVoicing.CLEAN_US}) {
            AmpSim lo = amp(v, .5f, 0f, .5f), hi = amp(v, .5f, 1f, .5f);
            assertTrue(gain(hi, 500) > gain(lo, 500) + 4, v.toString());
        }
    }

    private static AmpSim amp(AmpVoicing v, float b, float m, float t) {
        AmpSim a = new AmpSim(SR);
        a.setVoicing(v);
        a.setCabinets(0);
        a.setParams(new float[]{.2f, b, m, t, .3f, .3f});
        return a;
    }

    @Test
    void randomKnobsAndHugeInputStayFinite() {
        Random r = new Random(3);
        java.util.List<Supplier<Effect>> all = new java.util.ArrayList<>(java.util.List.of(() -> new Overdrive(SR), () -> new Distortion(SR), () -> new RatDist(SR),
                () -> new MuffFuzz(SR), () -> new Compressor(SR), () -> new Chorus(SR), () -> new Delay(SR), () -> new Reverb(SR)));
        for (AmpVoicing v : AmpVoicing.values()) all.add(() -> v.create(SR));
        for (Supplier<Effect> s : all) {
            Effect e = s.get();
            float[] b = new float[256], p = new float[e instanceof AmpSim ? 6 : 3];
            float peak = 0;
            for (int k = 0; k < 600; k++) {
                if (k % 5 == 0) for (int i = 0; i < p.length; i++) p[i] = r.nextInt(4) == 0 ? r.nextInt(2) : r.nextFloat();
                float amp = k % 50 < 5 ? 8f : .4f;                                 // 输入增益开满时也可能这么大
                for (int i = 0; i < 256; i++) b[i] = k < 500 ? amp * (r.nextFloat() * 2 - 1) : 0;
                e.setParams(p.clone());
                e.process(b, 256);
                for (float y : b) { assertTrue(Float.isFinite(y), e.getClass().getSimpleName()); peak = Math.max(peak, Math.abs(y)); }
            }
            assertTrue(peak < 60, e.getClass().getSimpleName() + " peak " + peak);
        }
    }

    /** 无论一次给多少样本，结果都一样。 */
    @Test
    void blockSizeDoesNotMatter() {
        for (AmpVoicing v : AmpVoicing.values()) {
            Effect a = v.create(SR), b = v.create(SR);
            float[] x = new float[3000];
            for (int i = 0; i < x.length; i++) x[i] = (float) (.2 * Math.sin(i * .05));
            float[] y = x.clone();
            a.process(x, x.length);
            for (int o = 0; o < y.length; ) {
                int n = Math.min(37, y.length - o);
                float[] q = java.util.Arrays.copyOfRange(y, o, o + n);
                b.process(q, n);
                System.arraycopy(q, 0, y, o, n);
                o += n;
            }
            assertArrayEquals(x, y, 1e-5f);
        }
    }

    /** 静音时要真的安静：没有直流、没有自激。 */
    @Test
    void silenceInSilenceOut() {
        for (AmpVoicing v : AmpVoicing.values()) {
            Effect a = v.create(SR);
            float[] b = new float[48000];
            a.process(b, b.length);
            for (int i = 24000; i < b.length; i++) assertTrue(Math.abs(b[i]) < 1e-4, v + " " + b[i]);
        }
    }
}
