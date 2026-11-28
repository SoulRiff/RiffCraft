package dev.riffcraft.audio.dsp;

/** 相位：4 级一阶全通（约 200–1600 Hz 指数扫频）+ 正弦 LFO + 反馈，与干声各半混合。参数：rate、depth、feedback。 */
public final class Phaser implements Effect {
    private final float sr;
    private final float[] z = new float[4];
    private double phase;
    private float rate = 0.5f, depth = 0.7f, fb = 0.3f, a, last;
    private int count;

    public Phaser(float sr) { this.sr = sr; }

    @Override
    public void setParams(float[] p) {
        rate = 0.1f + p[0] * p[0] * 4.9f;
        depth = p[1];
        fb = p[2] * 0.75f;
    }

    @Override
    public void process(float[] buf, int n) {
        double inc = 2 * Math.PI * rate / sr;
        for (int i = 0; i < n; i++) {
            if ((count++ & 15) == 0) {          // 每 16 个样本重算一次全通系数
                float lfo = (float) (0.5 + 0.5 * Math.sin(phase));
                float f = (float) (200 * Math.pow(8, 0.5 + depth * (lfo - 0.5)));
                float t = (float) Math.tan(Math.PI * f / sr);
                a = (t - 1) / (t + 1);
            }
            phase += inc;
            if (phase > 2 * Math.PI) phase -= 2 * Math.PI;
            float x = buf[i];
            float v = x + fb * last;
            for (int k = 0; k < 4; k++) {
                float y = a * v + z[k];
                z[k] = v - a * y;
                v = y;
            }
            last = v;
            buf[i] = 0.5f * (x + v);
        }
    }

    @Override
    public void reset() { java.util.Arrays.fill(z, 0f); last = 0; }
}
