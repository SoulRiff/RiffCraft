package dev.riffcraft.audio.dsp;

/** 绿色过载（TS 风格）：中频突出的软削波，干信号并联。旋钮：DRIVE / TONE / LEVEL。 */
public final class Overdrive implements Effect {
    private final Biquad pre, post, tone, outHp;
    private float drive = 0.5f, toneV = 0.5f, level = 0.5f;

    public Overdrive(float sr) {
        pre = new Biquad(sr, Biquad.HP, 720, 0.707, 0);
        post = new Biquad(sr, Biquad.LP, 6000, 0.707, 0);
        tone = new Biquad(sr, Biquad.LP, 2000, 0.707, 0);
        outHp = new Biquad(sr, Biquad.HP, 40, 0.707, 0);
    }

    @Override
    public void setParams(float[] p) {
        drive = p[0]; toneV = p[1]; level = p[2];
        tone.set(Biquad.LP, 700 + toneV * toneV * 5300, 0.707, 0);
    }

    @Override
    public void process(float[] buf, int n) {
        float gain = 2f + drive * drive * 90f;
        float outGain = level * level * 2.2f;
        for (int i = 0; i < n; i++) {
            float x = buf[i];
            float hp = pre.process(x);
            float clipped = (float) Math.tanh(hp * gain) * 0.45f;
            float y = post.process(x * 0.6f + clipped);
            y = tone.process(y);
            buf[i] = outHp.process(y) * outGain;
        }
    }
}
