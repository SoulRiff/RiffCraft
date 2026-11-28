package dev.riffcraft.audio.dsp;

/**
 * 压缩（致敬经典光学/OTA 单旋钮压缩一类）：前馈峰值包络 → 增益计算 → 输出补偿。
 * 参数：sustain（越大阈值越低、比例越高）、attack（起音 1–50 ms）、level（输出）。
 */
public final class Compressor implements Effect {
    private final float sr;
    private float env, threshDb = -20f, ratio = 4f, attackCoef, releaseCoef, makeup = 1f;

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
        releaseCoef = (float) Math.exp(-1.0 / (sr * 0.15));
        // 补偿：抵消阈值处约一半的衰减，最多 8 倍，再乘输出旋钮
        float comp = (float) Math.pow(10, (-threshDb * (1 - 1 / ratio) * 0.5f) / 20f);
        makeup = Math.min(comp, 8f) * (0.25f + p[2] * 1.25f);
    }

    @Override
    public void process(float[] buf, int n) {
        for (int i = 0; i < n; i++) {
            float x = buf[i], a = Math.abs(x);
            env = a > env ? attackCoef * env + (1 - attackCoef) * a : releaseCoef * env + (1 - releaseCoef) * a;
            float lvlDb = (float) (20 * Math.log10(env + 1e-9));
            float over = lvlDb - threshDb;
            float gainDb = over > 0 ? -over * (1 - 1 / ratio) : 0;
            float g = (float) Math.pow(10, gainDb / 20f) * makeup;
            buf[i] = (float) Math.tanh(x * g);    // 软限幅，不会爆音
        }
    }

    @Override
    public void reset() { env = 0; }
}
