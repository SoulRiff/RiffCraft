package dev.riffcraft.audio.dsp;

/** 模拟风格延迟：反馈回路里有低通和轻微饱和，重复音会越来越暗。旋钮：TIME / FEEDBACK / MIX。 */
public final class Delay implements Effect {
    private final float sr;
    private final float[] line;
    private int write;
    private float timeSamples, targetSamples;
    private float feedback = 0.35f, mix = 0.35f;
    private final Biquad damp, lowCut;

    public Delay(float sr) {
        this.sr = sr;
        this.line = new float[(int) (sr * 1.2f) + 4];
        damp = new Biquad(sr, Biquad.LP, 2800, 0.707, 0);
        lowCut = new Biquad(sr, Biquad.HP, 120, 0.707, 0);
        targetSamples = timeSamples = sr * 0.35f;
    }

    @Override
    public void setParams(float[] p) {
        targetSamples = (0.04f + p[0] * 0.96f) * sr;
        feedback = p[1] * 0.92f;
        mix = p[2];
    }

    @Override
    public void process(float[] buf, int n) {
        int len = line.length;
        for (int i = 0; i < n; i++) {
            timeSamples += (targetSamples - timeSamples) * 0.0005f; // 平滑改变时间，像模拟延迟那样“变调”
            float rp = write - timeSamples;
            while (rp < 0) rp += len;
            int i0 = (int) rp;
            int i1 = (i0 + 1) % len;
            float frac = rp - i0;
            float delayed = line[i0] * (1 - frac) + line[i1] * frac;
            float x = buf[i];
            float fb = damp.process(lowCut.process(delayed * feedback));
            line[write] = x + (float) Math.tanh(fb);
            write = (write + 1) % len;
            buf[i] = x + delayed * mix * 1.2f;
        }
    }

    @Override
    public void reset() { java.util.Arrays.fill(line, 0); }
}
