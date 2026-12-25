package dev.riffcraft.audio.dsp;

/** RBJ Audio EQ Cookbook 双二阶滤波器。 */
public final class Biquad {
    private final float sr;
    private double b0 = 1, b1, b2, a1, a2, z1, z2;
    private int kind = -1;
    private double lf, lq, lg;

    public static final int LP = 0, HP = 1, PEAK = 2, LOWSHELF = 3, HIGHSHELF = 4;

    public Biquad(float sampleRate) { this.sr = sampleRate; }

    public Biquad(float sampleRate, int kind, double f, double q, double gainDb) {
        this(sampleRate);
        set(kind, f, q, gainDb);
    }

    public void set(int k, double f, double q, double gainDb) {
        if (k == kind && f == lf && q == lq && gainDb == lg) return;
        kind = k; lf = f; lq = q; lg = gainDb;
        f = Math.min(f, sr * 0.45);
        double w0 = 2 * Math.PI * f / sr, cs = Math.cos(w0), sn = Math.sin(w0);
        double alpha = sn / (2 * q);
        double A = Math.pow(10, gainDb / 40);
        double nb0, nb1, nb2, na0, na1, na2;
        switch (k) {
            case LP -> { nb0 = (1 - cs) / 2; nb1 = 1 - cs; nb2 = (1 - cs) / 2; na0 = 1 + alpha; na1 = -2 * cs; na2 = 1 - alpha; }
            case HP -> { nb0 = (1 + cs) / 2; nb1 = -(1 + cs); nb2 = (1 + cs) / 2; na0 = 1 + alpha; na1 = -2 * cs; na2 = 1 - alpha; }
            case PEAK -> { nb0 = 1 + alpha * A; nb1 = -2 * cs; nb2 = 1 - alpha * A; na0 = 1 + alpha / A; na1 = -2 * cs; na2 = 1 - alpha / A; }
            case LOWSHELF -> {
                double s = 2 * Math.sqrt(A) * (sn / 2 * Math.sqrt(2));
                nb0 = A * ((A + 1) - (A - 1) * cs + s); nb1 = 2 * A * ((A - 1) - (A + 1) * cs); nb2 = A * ((A + 1) - (A - 1) * cs - s);
                na0 = (A + 1) + (A - 1) * cs + s; na1 = -2 * ((A - 1) + (A + 1) * cs); na2 = (A + 1) + (A - 1) * cs - s;
            }
            default -> {
                double s = 2 * Math.sqrt(A) * (sn / 2 * Math.sqrt(2));
                nb0 = A * ((A + 1) + (A - 1) * cs + s); nb1 = -2 * A * ((A - 1) + (A + 1) * cs); nb2 = A * ((A + 1) + (A - 1) * cs - s);
                na0 = (A + 1) - (A - 1) * cs + s; na1 = 2 * ((A - 1) - (A + 1) * cs); na2 = (A + 1) - (A - 1) * cs - s;
            }
        }
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0;
    }

    public float process(float x) { return (float) run(x); }

    double run(double x) {
        double y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        if (z1 < 1e-25 && z1 > -1e-25) z1 = 0;
        if (z2 < 1e-25 && z2 > -1e-25) z2 = 0;
        return y;
    }

    public void reset() { z1 = z2 = 0; }
}
