package dev.riffcraft.audio.dsp;

/**
 * 压缩（OTA 单旋钮压缩一类）：峰值包络 → 软拐点增益 → 输出补偿。释放分两段：刚拨完回得快、之后回得慢，延音平滑不"喘"。
 * 参数：sustain（越大阈值越低、比例越高）、attack（起音 1–50 ms）、level（输出）。
 */
public final class Compressor implements Effect {
    private final float sr;
    private int count;
    private float target = 1;
    private float env, slow, gainNow = 1, threshDb = -20f, ratio = 4f, attackCoef, releaseCoef, slowCoef, makeup = 1f;

    public Compressor(float sr) {
        this.sr = sr;
        setParams(new float[]{0.5f, 0.3f, 0.5f});
    }

    @Override
    public void setParams(float[] p) {
        threshDb = -10f - p[0] * 30f;
        ratio = 2f + p[0] * 8f;
        float attackMs = 1f + p[1] * 49f;
        attackCoef = (float) Math.exp(-1.0 / (sr * attackMs / 1000.0));
        releaseCoef = (float) Math.exp(-1.0 / (sr * 0.09));
        slowCoef = (float) Math.exp(-1.0 / (sr * 0.45));
        // 补偿：抵消阈值处约一半的衰减，最多 8 倍，再乘输出旋钮
        float comp = (float) Math.pow(10, (-threshDb * (1 - 1 / ratio) * 0.5f) / 20f);
        makeup = Math.min(comp, 8f) * (0.25f + p[2] * 1.25f);
    }

    @Override
    public void process(float[] buf, int n) {
        for (int i = 0; i < n; i++) {
            float x = buf[i], a = Math.abs(x);
            env = a > env ? attackCoef * env + (1 - attackCoef) * a : releaseCoef * env + (1 - releaseCoef) * a;
            slow = slowCoef * slow + (1 - slowCoef) * env;
            if ((count++ & 7) == 0) {
                float over = (float) (20 * Math.log10(Math.max(env, slow) + 1e-9)) - threshDb, knee = 5;
                float o = over <= -knee ? 0 : over >= knee ? over : (over + knee) * (over + knee) / (4 * knee);
                target = (float) Math.pow(10, -o * (1 - 1 / ratio) / 20f) * makeup;
            }
            gainNow += .08f * (target - gainNow);
            buf[i] = (float) Pots.rail(x * gainNow, .95);    // 只在快到顶时才限幅，平时不染色
        }
    }

    @Override
    public void reset() { env = slow = 0; }
}
