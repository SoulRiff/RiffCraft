package dev.riffcraft.audio.dsp;

import dev.riffcraft.audio.dsp.AcousticBody.Type;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class AcousticBodyTest {
    static final float[] RATES = {44100f, 48000f, 96000f};
    static final int B = 256;
    /** 箱体空气共振峰标称频率（±10% 验收）。 */
    static final double D_HZ = 95, JUMBO_HZ = 88, GA_HZ = 105;

    // ---------- 测量工具 ----------

    /** 分块处理整个数组（模拟音频回调）。 */
    static void run(AcousticBody ab, float[] x) {
        float[] blk = new float[B];
        for (int off = 0; off < x.length; off += B) {
            int n = Math.min(B, x.length - off);
            System.arraycopy(x, off, blk, 0, n);
            ab.process(blk, n);
            System.arraycopy(blk, 0, x, off, n);
        }
    }

    static double rms(float[] b, int from) {
        double s = 0;
        for (int i = from; i < b.length; i++) s += (double) b[i] * b[i];
        return Math.sqrt(s / (b.length - from));
    }

    static double db(double r) { return 20 * Math.log10(r); }

    /** 稳态正弦增益（dB），小幅度 0.02 使压缩不介入。 */
    static double gainDb(AcousticBody ab, float sr, double hz) {
        ab.reset();
        int settle = (int) (sr * 0.25), meas = (int) (sr * 0.25);
        float[] x = new float[settle + meas];
        for (int i = 0; i < x.length; i++) x[i] = (float) (0.02 * Math.sin(2 * Math.PI * hz * i / sr));
        double in = rms(x, settle);
        run(ab, x);
        return db(rms(x, settle) / in);
    }

    /** 频带电平：中心频率 ±1/6 倍频程内 5 个点的平均 dB（平滑掉早期反射的梳状起伏）。 */
    static double bandDb(AcousticBody ab, float sr, double fc) {
        double s = 0;
        for (int k = -2; k <= 2; k++) s += gainDb(ab, sr, fc * Math.pow(2, k / 12.0));
        return s / 5;
    }

    /** 在 55–170 Hz 内按 1 Hz 步长找共振峰。 */
    static double peakHz(AcousticBody ab, float sr) {
        double best = -1e9, bestHz = 0;
        for (int hz = 55; hz <= 170; hz++) {
            double g = gainDb(ab, sr, hz);
            if (g > best) { best = g; bestHz = hz; }
        }
        return bestHz;
    }

    /** 箱体频段（50–400 Hz，1/12 倍频程）平均增益：越大说明低频共鸣越宽厚。 */
    static double bodyBandDb(AcousticBody ab, float sr) {
        double s = 0;
        for (int k = 0; k <= 36; k++) s += gainDb(ab, sr, 50 * Math.pow(2, k / 12.0));
        return s / 37;
    }

    /** 共振峰到其下方 1/1.6 处的落差（dB）：越小峰越宽。 */
    static double shoulderDropDb(AcousticBody ab, float sr, double peak) {
        return gainDb(ab, sr, peak) - gainDb(ab, sr, peak / 1.6);
    }

    /** 粉噪（Paul Kellet 滤波），RMS 归一到 target。 */
    static float[] pink(float sr, double seconds, double target, long seed) {
        Random r = new Random(seed);
        float[] x = new float[(int) (sr * seconds)];
        double b0 = 0, b1 = 0, b2 = 0, b3 = 0, b4 = 0, b5 = 0, b6 = 0;
        for (int i = 0; i < x.length; i++) {
            double w = r.nextGaussian();
            b0 = 0.99886 * b0 + w * 0.0555179; b1 = 0.99332 * b1 + w * 0.0750759;
            b2 = 0.96900 * b2 + w * 0.1538520; b3 = 0.86650 * b3 + w * 0.3104856;
            b4 = 0.55000 * b4 + w * 0.5329522; b5 = -0.7616 * b5 - w * 0.0168980;
            x[i] = (float) (b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362);
            b6 = w * 0.115926;
        }
        double k = target / rms(x, 0);
        for (int i = 0; i < x.length; i++) x[i] *= (float) k;
        return x;
    }

    /** 合成拨弦（Karplus-Strong）：E2/A2/D3/G3/B3/E4 依次拨，每音 0.6 s，峰值约 peak。 */
    static float[] pluck(float sr, double peak, long seed) {
        double[] notes = {82.41, 110.0, 146.83, 196.0, 246.94, 329.63};
        int per = (int) (sr * 0.6);
        float[] x = new float[per * notes.length];
        Random r = new Random(seed);
        for (int k = 0; k < notes.length; k++) {
            int p = Math.max(2, (int) Math.round(sr / notes[k]));
            double[] line = new double[p];
            for (int i = 0; i < p; i++) line[i] = r.nextDouble() * 2 - 1;
            int idx = 0;
            double prev = 0;
            for (int i = 0; i < per; i++) {
                double v = line[idx];
                double nxt = 0.996 * 0.5 * (v + line[(idx + 1) % p]);
                line[idx] = nxt;
                idx = (idx + 1) % p;
                // 一阶低通让拨弦更像拾音器输出
                prev = prev + 0.35 * (v - prev);
                x[k * per + i] = (float) prev;
            }
        }
        float pk = 0;
        for (float v : x) pk = Math.max(pk, Math.abs(v));
        for (int i = 0; i < x.length; i++) x[i] *= (float) (peak / pk);
        return x;
    }

    // ---------- 测试 ----------

    @Test void fromBodyMapsKnownIdsOnly() {
        assertEquals(Type.D_TYPE, Type.fromBody("d_type"));
        assertEquals(Type.JUMBO, Type.fromBody("jumbo"));
        assertEquals(Type.GA_CUT, Type.fromBody("ga_cut"));
        assertNull(Type.fromBody(null));
        assertNull(Type.fromBody("strat"));
        assertNull(Type.fromBody(""));
    }

    @Test void nullTypeIsBitExactPassThrough() {
        for (float sr : RATES) {
            AcousticBody ab = new AcousticBody(sr);
            float[] x = pink(sr, 1, 0.2, 1), ref = x.clone();
            run(ab, x);
            assertArrayEquals(ref, x, "sr " + sr);
            // 换到某型再换回 null，淡变结束后也是逐位直通
            ab.setType(Type.D_TYPE);
            run(ab, pink(sr, 0.2, 0.2, 2));
            ab.setType(null);
            run(ab, pink(sr, 0.2, 0.2, 3));
            float[] y = pink(sr, 0.5, 0.2, 4), yref = y.clone();
            run(ab, y);
            assertArrayEquals(yref, y, "back to null, sr " + sr);
        }
    }

    @Test void airResonancePeakAtTypeFrequency() {
        for (float sr : RATES) {
            AcousticBody ab = new AcousticBody(sr);
            ab.setType(Type.D_TYPE);
            assertEquals(D_HZ, peakHz(ab, sr), D_HZ * 0.10, "D peak, sr " + sr);
            ab.setType(Type.JUMBO);
            assertEquals(JUMBO_HZ, peakHz(ab, sr), JUMBO_HZ * 0.10, "Jumbo peak, sr " + sr);
            ab.setType(Type.GA_CUT);
            assertEquals(GA_HZ, peakHz(ab, sr), GA_HZ * 0.10, "GA peak, sr " + sr);
        }
    }

    @Test void acousticShapeAndRelativeCharacter() {
        for (float sr : RATES) {
            AcousticBody ab = new AcousticBody(sr);
            double[][] lv = new double[3][];
            for (Type t : Type.values()) {
                ab.setType(t);
                lv[t.ordinal()] = new double[]{bandDb(ab, sr, 100), bandDb(ab, sr, 1000), bandDb(ab, sr, 6000)};
                double[] l = lv[t.ordinal()];
                String m = t + " sr " + sr + " 100/1k/6k=" + l[0] + "/" + l[1] + "/" + l[2];
                assertTrue(l[0] > l[1] + 3, "body lows over honk band: " + m);
                assertTrue(l[2] > l[1] + 2, "top air over honk band: " + m);
                assertTrue(l[1] < 0, "honk band scooped: " + m);
            }
            double[] d = lv[0], j = lv[1], g = lv[2];
            // D 低频最强（相对中频），GA 低频最少
            assertTrue(d[0] - d[1] > j[0] - j[1], "D lows > Jumbo lows, sr " + sr);
            assertTrue(j[0] - j[1] > g[0] - g[1], "Jumbo lows > GA lows, sr " + sr);
            assertTrue(g[0] < d[0] && g[0] < j[0], "GA least absolute low end, sr " + sr);
            // GA 最亮
            assertTrue(g[2] - g[1] > d[2] - d[1], "GA sparkle > D, sr " + sr);
            assertTrue(g[2] - g[1] > j[2] - j[1], "GA sparkle > Jumbo, sr " + sr);
        }
    }

    @Test void jumboIsBroadestAndLoudest() {
        float sr = 48000f;
        AcousticBody ab = new AcousticBody(sr);
        double[] body = new double[3], drop = new double[3], loud = new double[3];
        float[] src = pink(sr, 4, 0.07, 11);
        for (Type t : Type.values()) {
            int o = t.ordinal();
            ab.setType(t);
            body[o] = bodyBandDb(ab, sr);
            drop[o] = shoulderDropDb(ab, sr, peakHz(ab, sr));
            ab.reset();
            float[] x = src.clone();
            run(ab, x);
            loud[o] = db(rms(x, (int) sr) / rms(src, (int) sr));
        }
        String m = " D/J/GA body " + body[0] + "/" + body[1] + "/" + body[2] + " drop " + drop[0] + "/" + drop[1] + "/" + drop[2]
                + " loud " + loud[0] + "/" + loud[1] + "/" + loud[2];
        assertTrue(body[1] > body[0] && body[1] > body[2], "Jumbo broadest body band" + m);
        assertTrue(drop[1] < drop[0] && drop[1] < drop[2], "Jumbo widest air peak" + m);
        assertTrue(loud[1] > loud[0] && loud[1] > loud[2], "Jumbo loudest" + m);
    }

    @Test void rmsNeutralOnPinkNoiseAndPluck() {
        for (float sr : RATES) {
            AcousticBody ab = new AcousticBody(sr);
            float[] pn = pink(sr, 4, 0.07, 21), pl = pluck(sr, 0.35, 22);
            for (Type t : Type.values()) {
                ab.setType(t);
                ab.reset();
                float[] x = pn.clone();
                run(ab, x);
                double gp = db(rms(x, (int) (sr * 0.5)) / rms(pn, (int) (sr * 0.5)));
                assertEquals(0, gp, 1.5, "pink RMS " + t + " sr " + sr);
                ab.reset();
                x = pl.clone();
                run(ab, x);
                double gk = db(rms(x, 0) / rms(pl, 0));
                assertEquals(0, gk, 1.5, "pluck RMS " + t + " sr " + sr);
            }
        }
    }

    @Test void stableUnderFullScaleWhiteNoise() {
        for (float sr : RATES) {
            for (Type t : Type.values()) {
                AcousticBody ab = new AcousticBody(sr);
                ab.setType(t);
                Random r = new Random(31);
                float[] blk = new float[B];
                float mx = 0;
                int blocks = (int) (sr * 10 / B);
                for (int k = 0; k < blocks; k++) {
                    for (int i = 0; i < B; i++) blk[i] = r.nextFloat() * 2 - 1;
                    ab.process(blk, B);
                    for (int i = 0; i < B; i++) {
                        assertFalse(Float.isNaN(blk[i]) || Float.isInfinite(blk[i]), t + " sr " + sr);
                        mx = Math.max(mx, Math.abs(blk[i]));
                    }
                }
                assertTrue(mx < 4f, "blow-up " + t + " sr " + sr + " max " + mx);
            }
        }
    }

    @Test void typeSwitchHasNoClick() {
        for (float sr : RATES) {
            AcousticBody ab = new AcousticBody(sr);
            Type[] seq = {Type.D_TYPE, Type.JUMBO, Type.GA_CUT, null, Type.JUMBO, Type.D_TYPE, null, Type.GA_CUT};
            float[] blk = new float[B];
            long n = 0;
            float last = 0, steady = 0, sw = 0;
            boolean first = true;
            for (int s = 0; s < seq.length; s++) {
                ab.setType(seq[s]);
                int blocks = (int) (sr * 0.1 / B);
                for (int k = 0; k < blocks; k++) {
                    for (int i = 0; i < B; i++) blk[i] = (float) (0.3 * Math.sin(2 * Math.PI * 220 * (n++) / sr));
                    ab.process(blk, B);
                    for (int i = 0; i < B; i++) {
                        if (!first) {
                            float j = Math.abs(blk[i] - last);
                            if (k < 4) sw = Math.max(sw, j); else steady = Math.max(steady, j);
                        }
                        first = false;
                        last = blk[i];
                    }
                }
            }
            // 换型附近的最大跳变不超过稳态最大跳变的 1.5 倍（0.3 幅 220 Hz 正弦本身最大跳变约 0.009@44.1k）
            assertTrue(sw < steady * 1.5f + 1e-4f, "switch jump " + sw + " vs steady " + steady + " sr " + sr);
        }
    }

    @Test void processAllocatesNothing() {
        var mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        Assumptions.assumeTrue(mx.isThreadAllocatedMemoryEnabled());
        AcousticBody ab = new AcousticBody(48000f);
        float[] b = new float[B];
        Type[] types = {Type.D_TYPE, Type.JUMBO, Type.GA_CUT, null};
        long tid = Thread.currentThread().getId();
        Runnable cycle = new Runnable() {
            int c;
            @Override public void run() {
                for (int i = 0; i < B; i++) b[i] = (float) Math.sin(i * 0.05) * 0.3f;
                if ((c++ & 63) == 0) ab.setType(types[(c >> 6) & 3]);
                if ((c & 1023) == 0) ab.reset();
                ab.process(b, B);
            }
        };
        for (int i = 0; i < 20_000; i++) cycle.run();
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 50_000; i++) cycle.run();
        assertTrue(mx.getThreadAllocatedBytes(tid) - before <= 1024);
    }
}
