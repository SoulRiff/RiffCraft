package dev.riffcraft.audio.dsp;

/** 过采样（默认 4 倍，硬削波用 8 倍）：削波产生的高次谐波在高采样率里先滤掉再抽取，不会折回可听频段变成"数码毛刺"。 */
final class Oversampler {
    static final int OS = 4;
    /** 10 阶巴特沃斯（5 个二阶节）的 Q。 */
    private static final double[] Q = {0.5062, 0.5612, 0.7071, 1.1013, 3.1962};
    private final Biquad[] up = new Biquad[Q.length], down = new Biquad[Q.length];

    interface Stage { double next(double v); }

    private final int os;

    Oversampler(float sr) { this(sr, OS); }

    Oversampler(float sr, int factor) {
        os = factor;
        double hz = Math.min(18500, sr * .4);
        for (int i = 0; i < Q.length; i++) {
            up[i] = new Biquad(sr * os, Biquad.LP, hz, Q[i], 0);
            down[i] = new Biquad(sr * os, Biquad.LP, hz, Q[i], 0);
        }
    }

    double process(double x, Stage f) {
        double out = 0;
        for (int k = 0; k < os; k++) {
            double u = k == 0 ? x * os : 0;
            for (Biquad b : up) u = b.run(u);
            u = f.next(u);
            for (Biquad b : down) u = b.run(u);
            out = u;
        }
        return out;
    }

    void reset() { for (int i = 0; i < Q.length; i++) { up[i].reset(); down[i].reset(); } }
}
