package dev.riffcraft.audio.dsp;

/**
 * 推挽功放：倒相级（先软后硬）→ 两只功率管各放大半个周期（偏置决定交越处的圆滑程度）→ 输出变压器。
 * 动态部分：电源下垂（大音量时供电掉下来，音头之后往下"沉"再弹回）、栅流让偏置变冷（持续推过头时更粗糙）。
 * 输入 1.0 ≈ 刚好满功率。
 */
final class PowerAmp {
    private static final int N = 2048;
    private static final double LO = -4, HI = 4, SCALE = (N - 1) / (HI - LO);
    /** 单只功率管：截止 → 弯曲 → 线性 → 屏极到底。 */
    private static final double[] TUBE = new double[N];

    static {
        for (int i = 0; i < N; i++) {
            double x = LO + i / SCALE, t = Math.pow(.16 * Math.log1p(Math.exp(x / .16)), 1.15);
            TUBE[i] = t / Math.pow(1 + Math.pow(t / 1.08, 5), .2);
        }
    }

    private final SoftRail inverter = new SoftRail(1.75, 1.55, .35);
    private final double sagA, sagR, shiftA, shiftR, hpA, lpA;
    private double bias, sagAmt, env, shift, hp, lp;

    PowerAmp(double sr) {
        double dt = 1 / sr;
        sagA = dt / .012;
        sagR = dt / .11;
        shiftA = dt / .02;
        shiftR = dt / .07;
        hpA = 2 * Math.PI * 28 * dt;
        lpA = 1 - Math.exp(-2 * Math.PI * 14000 * dt);
    }

    /** bias：0.2 = 甲乙类，0.5 以上接近甲类；sag：满功率时供电掉多少（0.2 = 20%）。 */
    void set(double bias, double sag) { this.bias = bias; sagAmt = sag; }

    private static double tube(double x) {
        double p = (x - LO) * SCALE;
        if (p <= 0) return 0;
        if (p >= N - 1) return TUBE[N - 1];
        int i = (int) p;
        return TUBE[i] + (TUBE[i + 1] - TUBE[i]) * (p - i);
    }

    double process(double x) {
        double v = inverter.process(x), supply = 1 - sagAmt * env, b = bias - shift, u = v / supply;
        double y = supply * (tube(b + u) - tube(b - u));
        double a = Math.abs(y);
        env += (a > env ? sagA : sagR) * (a - env);
        double over = Math.max(0, Math.abs(u) - .95) * .35;
        shift += (over > shift ? shiftA : shiftR) * (over - shift);
        hp += hpA * (y - hp);
        lp += lpA * (y - hp - lp);
        return lp;
    }

    void reset() { inverter.reset(); env = shift = hp = lp = 0; }
}
