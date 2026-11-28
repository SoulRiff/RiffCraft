package dev.riffcraft.audio.dsp;

/** 自动哇音（包络滤波）：拨弦越重，带通中心频率越高（约 350–2500 Hz）。参数：sens、resonance、mix。 */
public final class AutoWah implements Effect {
    private final float sr;
    private final float atk, rel;
    private float env, sens = 0.5f, q = 3f, mix = 1f, fc = 350f;
    private float ic1, ic2, a1, a2, a3, k;
    private int count;

    public AutoWah(float sr) {
        this.sr = sr;
        atk = (float) Math.exp(-1.0 / (sr * 0.005));
        rel = (float) Math.exp(-1.0 / (sr * 0.08));
        coeffs(fc);
    }

    public float centerHz() { return fc; }

    @Override
    public void setParams(float[] p) {
        sens = p[0];
        q = 0.7f + p[1] * 6f;
        mix = p[2];
    }

    private void coeffs(float f) {
        float g = (float) Math.tan(Math.PI * f / sr);
        k = 1f / q;
        a1 = 1f / (1f + g * (g + k));
        a2 = g * a1;
        a3 = g * a2;
    }

    @Override
    public void process(float[] buf, int n) {
        for (int i = 0; i < n; i++) {
            float x = buf[i], ax = Math.abs(x);
            env = ax > env ? atk * env + (1 - atk) * ax : rel * env + (1 - rel) * ax;
            if ((count++ & 15) == 0) {
                float e = Math.min(1f, env * (1f + sens * 30f));
                fc = (float) (350 * Math.pow(2500.0 / 350.0, e));
                coeffs(fc);
            }
            // TPT 状态变量滤波器（带通）
            float v3 = x - ic2;
            float v1 = a1 * ic1 + a2 * v3;
            float v2 = ic2 + a2 * ic1 + a3 * v3;
            ic1 = 2 * v1 - ic1;
            ic2 = 2 * v2 - ic2;
            float wah = v1 * k * 2.5f;
            buf[i] = x * (1 - mix) + wah * mix;
        }
    }

    @Override
    public void reset() { ic1 = ic2 = env = 0; }
}
