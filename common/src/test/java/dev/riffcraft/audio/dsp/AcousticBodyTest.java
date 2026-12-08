package dev.riffcraft.audio.dsp;

import dev.riffcraft.audio.dsp.AcousticBody.Type;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
            double d = peakHz(ab, sr);
            assertEquals(D_HZ, d, D_HZ * 0.10, "D peak, sr " + sr);
            ab.setType(Type.JUMBO);
            double j = peakHz(ab, sr);
            assertEquals(JUMBO_HZ, j, JUMBO_HZ * 0.10, "Jumbo peak, sr " + sr);
            ab.setType(Type.GA_CUT);
            double g = peakHz(ab, sr);
            assertEquals(GA_HZ, g, GA_HZ * 0.10, "GA peak, sr " + sr);
            // 箱体越大共振越低：Jumbo < D < GA，各差至少 4 Hz（±10% 容差本身允许顺序颠倒，这里单独锁住）
            String m = " J/D/GA=" + j + "/" + d + "/" + g + " sr " + sr;
            assertTrue(j + 4 <= d, "Jumbo peak below D by >= 4 Hz" + m);
            assertTrue(d + 4 <= g, "D peak below GA by >= 4 Hz" + m);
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

    /** 终审 M8：HOT 试听调音（窄 Q、更大的峰）在三个采样率下也要 RMS 中性（±1.5 dB）、10 s 满幅噪声不发散。 */
    @ParameterizedTest(name = "HOT voicing at {0} Hz")
    @ValueSource(floats = {44100f, 48000f, 96000f})
    void hotVoicingIsRmsNeutralAndStable(float sr) {
        float[] pn = pink(sr, 4, 0.07, 21), pl = pluck(sr, 0.35, 22);
        for (Type t : Type.values()) {
            AcousticBody ab = new AcousticBody(sr);
            ab.setVoicing(AcousticBody.Voicing.HOT);
            ab.setType(t);
            ab.reset();
            float[] x = pn.clone();
            run(ab, x);
            assertEquals(0, db(rms(x, (int) (sr * 0.5)) / rms(pn, (int) (sr * 0.5))), 1.5, "HOT pink RMS " + t + " sr " + sr);
            ab.reset();
            x = pl.clone();
            run(ab, x);
            assertEquals(0, db(rms(x, 0) / rms(pl, 0)), 1.5, "HOT pluck RMS " + t + " sr " + sr);

            AcousticBody hot = new AcousticBody(sr);
            hot.setVoicing(AcousticBody.Voicing.HOT);
            hot.setType(t);
            java.util.Random r = new java.util.Random(31);
            float[] blk = new float[B];
            float mx = 0;
            int blocks = (int) (sr * 10 / B);
            for (int k = 0; k < blocks; k++) {
                for (int i = 0; i < B; i++) blk[i] = r.nextFloat() * 2 - 1;
                hot.process(blk, B);
                for (int i = 0; i < B; i++) {
                    assertTrue(Float.isFinite(blk[i]), "HOT non-finite " + t + " sr " + sr);
                    mx = Math.max(mx, Math.abs(blk[i]));
                }
            }
            assertTrue(mx < 4f, "HOT blow-up " + t + " sr " + sr + " max " + mx);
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

    @Test void forGuitarMapsCatalogBodiesAndFallsBack() {
        assertEquals(Type.D_TYPE, Type.forGuitar(true, "d_type"));
        assertEquals(Type.JUMBO, Type.forGuitar(true, "jumbo"));
        assertEquals(Type.GA_CUT, Type.forGuitar(true, "ga_cut"));
        // 旧版木吉他（无目录条目）或未知箱型：按 D 型
        assertEquals(Type.D_TYPE, Type.forGuitar(true, null));
        assertEquals(Type.D_TYPE, Type.forGuitar(true, "parlor"));
        // 电吉他一律不处理（即便 body 字符串碰巧是木吉他的）
        assertNull(Type.forGuitar(false, null));
        assertNull(Type.forGuitar(false, "s_type"));
        assertNull(Type.forGuitar(false, "jumbo"));
        // 目录里每把木吉他的 body 都是已知箱型（避免默默落到 D 型）
        for (var e : dev.riffcraft.catalog.GeneratedCatalog.GUITARS) {
            if (e.acoustic()) assertNotNull(Type.fromBody(e.body()), e.itemId() + " body " + e.body());
            else assertNull(Type.forGuitar(false, e.body()), e.itemId());
        }
    }

    /** M1：处理中途 reset() 也要先淡出再清状态，不能瞬间归零。 */
    @Test void midStreamResetHasNoClick() {
        for (float sr : RATES) {
            for (Type t : Type.values()) {
                AcousticBody ab = new AcousticBody(sr);
                ab.setType(t);
                float[] blk = new float[B];
                long n = 0;
                float last = 0, steady = 0, after = 0;
                int blocks = (int) (sr * 0.3 / B);
                for (int k = 0; k < blocks * 2; k++) {
                    if (k == blocks) ab.reset();
                    for (int i = 0; i < B; i++) blk[i] = (float) (0.3 * Math.sin(2 * Math.PI * 220 * (n++) / sr));
                    ab.process(blk, B);
                    for (int i = 0; i < B; i++) {
                        float j = Math.abs(blk[i] - last);
                        if (k >= blocks && k < blocks + 8) after = Math.max(after, j);
                        else if (k > blocks / 2) steady = Math.max(steady, j);
                        last = blk[i];
                    }
                }
                // 修复前瞬间归零：跳变约为稳态的 27–32 倍。修复后剩下的是清零后滤波器在 5 ms 淡入里重新起振，
                // 与换型同一路径（实测最多约 1.5 倍），这里给 2 倍。
                assertTrue(after < steady * 2f, "reset jump " + after + " vs steady " + steady + " " + t + " sr " + sr);
            }
        }
    }

    /** M2：轻压缩（2:1、阈值 -18 dBFS）：输入从 -30 抬到 -6 dBFS（+24 dB），输出应明显少涨（约 15–18 dB）。 */
    @Test void compressorIsGentle() {
        for (float sr : RATES) {
            for (Type t : Type.values()) {
                AcousticBody ab = new AcousticBody(sr);
                ab.setType(t);
                double[] out = new double[2];
                double[] amp = {Math.pow(10, -30 / 20.0), Math.pow(10, -6 / 20.0)};
                for (int a = 0; a < 2; a++) {
                    ab.reset();
                    int settle = (int) (sr * 0.5), meas = (int) (sr * 0.5);
                    float[] x = new float[settle + meas];
                    for (int i = 0; i < x.length; i++) x[i] = (float) (amp[a] * Math.sin(2 * Math.PI * 440 * i / sr));
                    run(ab, x);
                    out[a] = rms(x, settle);
                }
                double rise = db(out[1] / out[0]);
                assertTrue(rise < 21 && rise > 12, "output rise " + rise + " dB for +24 dB in, " + t + " sr " + sr);
            }
        }
    }

    /** M4：干路无延迟（冲激第 0 个样本就有输出），早期反射在抽头延迟处注入能量。 */
    @Test void impulseDryPathHasNoLatencyAndTapsInject() {
        for (float sr : RATES) {
            for (Type t : Type.values()) {
                AcousticBody ab = new AcousticBody(sr);
                ab.setType(t);
                run(ab, new float[(int) (sr * 0.1)]);          // 淡入结束、状态清零
                int len = (int) (sr * 0.02);
                float[] x = new float[len];
                x[0] = 0.1f;
                run(ab, x);
                assertNotEquals(0f, x[0], "dry path latency " + t + " sr " + sr);
                // 抽头处二阶差分（突起）明显高于它之前的平滑尾巴（只取抽头前的样本，免得把反射自身的尾巴算进参照）
                boolean any = false;
                StringBuilder m = new StringBuilder();
                for (int k = 0; k < 4; k++) {
                    int d = ab.tapDelay(k);
                    double at = Math.abs(x[d + 1] - 2 * x[d] + x[d - 1]);
                    double near = 0;
                    int cnt = 0;
                    for (int i = d - 14; i <= d - 3; i++) {
                        near += Math.abs(x[i + 1] - 2 * x[i] + x[i - 1]);
                        cnt++;
                    }
                    near /= cnt;
                    m.append(" tap").append(k).append('@').append(d).append(' ').append(at).append('/').append(near);
                    if (at > near * 3) any = true;
                }
                assertTrue(any, "no tap energy " + t + " sr " + sr + m);
            }
        }
    }

    /** M6：静音后压缩包络归零，不停在非规格化数上。 */
    @Test void envelopeFlushesToZeroInSilence() {
        float sr = 48000f;
        AcousticBody ab = new AcousticBody(sr);
        ab.setType(Type.D_TYPE);
        float[] x = new float[(int) (sr * 0.5)];
        for (int i = 0; i < x.length; i++) x[i] = (float) (0.5 * Math.sin(2 * Math.PI * 220 * i / sr));
        run(ab, x);
        assertTrue(ab.envelope() > 0f);
        run(ab, new float[(int) (sr * 10)]);
        assertEquals(0f, ab.envelope(), "envelope after 10 s silence");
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
