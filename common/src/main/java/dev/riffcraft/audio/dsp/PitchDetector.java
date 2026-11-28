package dev.riffcraft.audio.dsp;

/** 简化 YIN 音高检测（约 70–1000 Hz）。实例预分配缓冲，可在音频线程使用。 */
public final class PitchDetector {
    private final float[] d;

    public PitchDetector(int maxTau) { d = new float[maxTau + 2]; }

    public static float detect(float[] buf, int n, float sr) {
        return new PitchDetector((int) (sr / 70f)).run(buf, n, sr);
    }

    /** 返回频率（Hz），检测不到返回 0。 */
    public float run(float[] buf, int n, float sr) {
        int tauMin = (int) (sr / 1000f), tauMax = Math.min((int) (sr / 70f), d.length - 2);
        int win = n - tauMax;
        if (win < tauMax / 2) return 0;
        double energy = 0;
        for (int i = 0; i < win; i++) energy += buf[i] * buf[i];
        if (energy / win < 1e-6) return 0;
        d[0] = 1;
        double run = 0;
        for (int tau = 1; tau <= tauMax; tau++) {
            double s = 0;
            for (int i = 0; i < win; i++) {
                float diff = buf[i] - buf[i + tau];
                s += diff * diff;
            }
            run += s;
            d[tau] = (float) (s * tau / (run + 1e-12));
        }
        int best = -1;
        for (int tau = tauMin; tau < tauMax; tau++) {
            if (d[tau] < 0.15f) {
                while (tau + 1 < tauMax && d[tau + 1] < d[tau]) tau++;
                best = tau;
                break;
            }
        }
        if (best < 0) return 0;
        float a = d[best - 1], b = d[best], c = d[best + 1];
        float denom = a - 2 * b + c;
        float shift = Math.abs(denom) > 1e-9 ? 0.5f * (a - c) / denom : 0;
        return sr / (best + shift);
    }
}
