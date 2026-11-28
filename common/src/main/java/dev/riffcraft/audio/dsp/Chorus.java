package dev.riffcraft.audio.dsp;

/** 合唱：正弦 LFO 调制的短延迟（7–25 ms，线性插值）与干声混合。参数：rate、depth、mix。 */
public final class Chorus implements Effect {
    private final float sr;
    private final float[] line;
    private int w;
    private double phase;
    private float rate = 0.8f, depth = 0.5f, mix = 0.5f;

    public Chorus(float sr) {
        this.sr = sr;
        line = new float[(int) (sr * 0.05f) + 4];
    }

    @Override
    public void setParams(float[] p) {
        rate = 0.1f + p[0] * 2.9f;
        depth = p[1];
        mix = p[2];
    }

    @Override
    public void process(float[] buf, int n) {
        double inc = 2 * Math.PI * rate / sr;
        int len = line.length;
        for (int i = 0; i < n; i++) {
            float x = buf[i];
            line[w] = x;
            float lfo = (float) (0.5 + 0.5 * Math.sin(phase));
            phase += inc;
            if (phase > 2 * Math.PI) phase -= 2 * Math.PI;
            float d = (0.007f + depth * 0.018f * lfo) * sr;
            float rp = w - d;
            while (rp < 0) rp += len;
            int i0 = (int) rp;
            float f = rp - i0;
            float wet = line[i0 % len] * (1 - f) + line[(i0 + 1) % len] * f;
            buf[i] = x * (1f - 0.5f * mix) + wet * mix;
            w = (w + 1) % len;
        }
    }

    @Override
    public void reset() { java.util.Arrays.fill(line, 0f); w = 0; }
}
