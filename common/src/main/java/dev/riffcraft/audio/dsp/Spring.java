package dev.riffcraft.audio.dsp;

/**
 * 箱头里的弹簧混响：高频和低频在弹簧里跑得不一样快，所以每次回声都带"啾"的滑音。
 * 做法：两根弹簧，各是一条反馈环，环里有延迟和一串拉伸全通（提供色散）。只输出湿声。
 */
final class Spring {
    private static final int SECTIONS = 48, STRETCH = 4;
    private static final double A = .62;
    private final double[][] ap = new double[2][SECTIONS * STRETCH];
    private final double[][] line = new double[2][];
    private final int[] at = new int[2];
    private final double[] damp = new double[2];
    private int slot;
    private final Biquad hp, lp1, lp2, peak;

    Spring(float sr) {
        line[0] = new double[(int) (sr * .0331)];
        line[1] = new double[(int) (sr * .0413)];
        hp = new Biquad(sr, Biquad.HP, 170, .707, 0);
        lp1 = new Biquad(sr, Biquad.LP, 4200, .54, 0);
        lp2 = new Biquad(sr, Biquad.LP, 4200, 1.31, 0);
        peak = new Biquad(sr, Biquad.PEAK, 1900, .8, 3);
    }

    double process(double x) {
        double in = lp1.run(hp.run(x)), out = 0;
        int s = slot;
        for (int k = 0; k < 2; k++) {
            double[] z = ap[k], d = line[k];
            int p = at[k];
            damp[k] += .55 * (d[p] - damp[k]);
            double v = in - .84 * damp[k];
            for (int i = s; i < z.length; i += STRETCH) {
                double y = z[i] - A * v;
                z[i] = v + A * y;
                v = y;
            }
            d[p] = Math.abs(v) < 1e-20 ? 0 : v;
            at[k] = p + 1 == d.length ? 0 : p + 1;
            out += k == 0 ? damp[k] : -damp[k];
        }
        slot = s + 1 == STRETCH ? 0 : s + 1;
        return peak.run(lp2.run(out));
    }

    void reset() {
        for (int k = 0; k < 2; k++) {
            java.util.Arrays.fill(ap[k], 0);
            java.util.Arrays.fill(line[k], 0);
            damp[k] = 0;
        }
    }
}
