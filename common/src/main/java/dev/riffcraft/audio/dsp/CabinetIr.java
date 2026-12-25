package dev.riffcraft.audio.dsp;

import java.util.Random;

/**
 * 箱体 + 话筒的脉冲响应（32 毫秒，直接卷积，零延迟）。
 * 响应由喇叭的公开频响走向（低频共振、纸盆分割振动的 2–5 kHz 峰、之后的陡降）加上细密的纸盆共振起伏生成，
 * 取最小相位，再叠上箱板 / 地面的早期反射——不是任何录音采样，没有版权问题。
 */
final class CabinetIr {
    static final int TAPS = 1536;
    private static final int FFT = 8192;
    private static final java.util.Map<String, float[]> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    /** 频率（Hz）、电平（dB）成对给出，中间按对数频率平滑连接。 */
    private static double[] curve(AmpVoicing v) {
        return switch (v) {
            // 闭背 4×12，75 W 陶瓷单元：低频鼓、400–700 Hz 凹、3 kHz 咬、4.8 kHz 第二峰
            case BRIT -> new double[]{30, -24, 52, -6, 72, 5, 92, 8, 125, 5, 190, 0.5, 300, -3.4, 430, -5, 620, -3.8, 900, -1.3, 1300, 0, 1900, 2.6, 2700, 6, 3400, 5.2, 4300, 5.6, 5200, 0.5, 6300, -11, 8000, -22, 11000, -34, 16000, -48, 24000, -60};
            // 开背 2×12 美式单元：低频松、中低凹、3 kHz 往上亮而平顺
            case CLEAN_US -> new double[]{30, -30, 60, -13, 90, -2, 125, 1.5, 200, 0, 330, -1.2, 520, -1.8, 850, -0.9, 1300, 0, 2000, 1.3, 2900, 2.9, 3800, 2.3, 4800, 1.3, 5800, -4, 7000, -11, 9000, -19, 12000, -29, 16000, -40, 24000, -55};
            // 开背 2×12 铝镍钴单元：低频紧、2–2.6 kHz 铃音峰、5 kHz 以上还有空气感
            case CHIME -> new double[]{30, -30, 62, -8, 85, 2.5, 110, 5, 150, 3, 230, 0, 350, -2.4, 520, -3, 800, -1, 1200, 0, 1700, 2.2, 2300, 4.8, 3000, 4.4, 3900, 5.2, 5000, 3.2, 6200, -5, 7500, -12, 9500, -21, 12000, -30, 16000, -42, 24000, -56};
            // 大号闭背 4×12，60 W 单元：低频深、2.5–3.5 kHz 往前顶、5 kHz 后陡降
            case HIGH_GAIN -> new double[]{30, -20, 48, -4, 66, 6, 86, 9, 120, 6, 185, 1, 290, -3.5, 430, -5.5, 650, -4, 1000, -0.8, 1600, 1.6, 2400, 5, 3200, 4.8, 4100, 4.4, 5000, 0, 6000, -12, 7500, -23, 10000, -34, 16000, -50, 24000, -62};
            // 闭背 4×12，60 W 单元，话筒靠外：低中频厚、高频收得圆
            case THICK -> new double[]{30, -24, 50, -6, 70, 4, 95, 7, 135, 5, 210, 1.5, 320, -1.5, 480, -3, 750, -1.6, 1200, 0, 1800, 2, 2500, 4.2, 3300, 3.4, 4200, 2.6, 5000, -3, 6200, -15, 8000, -25, 11000, -37, 16000, -50, 24000, -62};
        };
    }

    static float[] of(AmpVoicing v, float sr) { return CACHE.computeIfAbsent(v + "@" + sr, k -> make(v, sr)); }

    private static float[] make(AmpVoicing v, float sr) {
        double[] c = curve(v), re = new double[FFT], im = new double[FFT];
        Random r = new Random(40 + v.ordinal());
        // 纸盆共振：从 600 Hz 起越往上越密、越尖
        int n = 26;
        double[] f0 = new double[n], q = new double[n], g = new double[n];
        for (int i = 0; i < n; i++) {
            double x = (i + r.nextDouble()) / n;
            f0[i] = 550 * Math.pow(18, x);
            q[i] = 5 + 9 * x + 4 * r.nextDouble();
            g[i] = (r.nextDouble() * 2 - 1) * (1.2 + 2.6 * x);
        }
        for (int i = 0; i <= FFT / 2; i++) {
            double hz = Math.max(20, i * (double) sr / FFT), db = at(c, hz);
            for (int k = 0; k < n; k++) {
                double d = q[k] * (hz / f0[k] - f0[k] / hz);
                db += g[k] / (1 + d * d);
            }
            re[i] = re[(FFT - i) % FFT] = db * Math.log(10) / 20;
        }
        // 最小相位：对数幅度 → 倒谱 → 折到因果一侧 → 指数还原
        fft(re, im, true);
        for (int i = 1; i < FFT; i++) {
            double m = i < FFT / 2 ? 2 : i == FFT / 2 ? 1 : 0;
            re[i] *= m;
            im[i] = 0;
        }
        im[0] = 0;
        fft(re, im, false);
        for (int i = 0; i < FFT; i++) {
            double m = Math.exp(re[i]), p = im[i];
            re[i] = m * Math.cos(p);
            im[i] = m * Math.sin(p);
        }
        fft(re, im, true);
        double[] h = new double[TAPS];
        System.arraycopy(re, 0, h, 0, TAPS);
        // 早期反射：开背箱后面绕过来的一份更明显
        boolean open = v == AmpVoicing.CLEAN_US || v == AmpVoicing.CHIME;
        double[][] refl = open ? new double[][]{{1.35, -.13}, {3.1, .07}, {7.9, .05}} : new double[][]{{.75, .08}, {2.3, -.05}, {8.3, .045}};
        double[] out = h.clone();
        for (double[] e : refl) {
            int d = (int) (e[0] * sr / 1000);
            double lp = 0;
            for (int i = d; i < TAPS; i++) {
                lp += .3 * (h[i - d] - lp);
                out[i] += e[1] * lp;
            }
        }
        float[] ir = new float[TAPS];
        for (int i = 0; i < TAPS; i++) {
            double w = i < TAPS * 3 / 4 ? 1 : .5 + .5 * Math.cos(Math.PI * (i - TAPS * .75) / (TAPS * .25));
            ir[i] = (float) (out[i] * w);
        }
        return ir;
    }

    private static double at(double[] c, double hz) {
        int n = c.length / 2, i = 0;
        if (hz <= c[0]) return c[1] - 12 * Math.log(c[0] / hz) / Math.log(2);
        while (i < n - 2 && c[2 * i + 2] < hz) i++;
        double t = Math.min(1, Math.log(hz / c[2 * i]) / Math.log(c[2 * i + 2] / c[2 * i]));
        double p1 = c[2 * i + 1], p2 = c[2 * i + 3], p0 = i > 0 ? c[2 * i - 1] : p1, p3 = i < n - 2 ? c[2 * i + 5] : p2;
        double m1 = slope(p0, p1, p2), m2 = slope(p1, p2, p3), s = t * t, u = s * t;
        return (2 * u - 3 * s + 1) * p1 + (u - 2 * s + t) * m1 + (3 * s - 2 * u) * p2 + (u - s) * m2;
    }

    /** 保单调的斜率：陡降处不会过冲出假峰。 */
    private static double slope(double a, double b, double c) {
        double x = b - a, y = c - b;
        return x * y <= 0 ? 0 : 2 * x * y / (x + y);
    }

    private static void fft(double[] re, double[] im, boolean inverse) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double a = (inverse ? 2 : -2) * Math.PI / len;
            for (int k = 0; k < len / 2; k++) {
                double cr = Math.cos(a * k), ci = Math.sin(a * k);
                for (int i = k; i < n; i += len) {
                    int j = i + len / 2;
                    double xr = re[j] * cr - im[j] * ci, xi = re[j] * ci + im[j] * cr;
                    re[j] = re[i] - xr; im[j] = im[i] - xi;
                    re[i] += xr; im[i] += xi;
                }
            }
        }
        if (inverse) for (int i = 0; i < n; i++) { re[i] /= n; im[i] /= n; }
    }

    // ---- 卷积 ----
    private static final int MAX = 512;
    private final float[] hist = new float[TAPS + MAX], out = new float[MAX];
    private float[] ir;

    void set(float[] ir) { this.ir = ir; }

    void process(float[] buf, int n) {
        for (int off = 0; off < n; off += MAX) {
            int m = Math.min(MAX, n - off);
            System.arraycopy(buf, off, hist, TAPS, m);
            java.util.Arrays.fill(out, 0, m, 0f);
            for (int k = 0; k < TAPS; k += 4) mac(ir[k], ir[k + 1], ir[k + 2], ir[k + 3], TAPS - k, m);
            System.arraycopy(out, 0, buf, off, m);
            System.arraycopy(hist, m, hist, 0, TAPS);
        }
    }

    /** 按"每个系数扫一遍整块"的顺序算，JIT 能自动向量化，比逐样本求和快好几倍。 */
    private void mac(float a, float b, float c, float d, int at, int m) {
        float[] x = hist, y = out;
        for (int i = 0; i < m; i++) y[i] += a * x[at + i] + b * x[at + i - 1] + c * x[at + i - 2] + d * x[at + i - 3];
    }

    void reset() { java.util.Arrays.fill(hist, 0f); }
}
