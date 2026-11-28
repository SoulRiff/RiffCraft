package dev.riffcraft.audio.dsp;

/** Big Muff 式法兹：两级串联削波（长延音）+ 中频凹陷音色（低通/高通按 tone 混合）。参数：sustain、tone、volume。 */
public final class MuffFuzz implements Effect {
    private final Biquad inHp, couple, lp, hp;
    private float g1 = 30f, g2 = 8f, tone = 0.5f, volume = 0.5f;

    public MuffFuzz(float sr) {
        inHp = new Biquad(sr, Biquad.HP, 80, 0.707, 0);
        couple = new Biquad(sr, Biquad.HP, 120, 0.707, 0);
        lp = new Biquad(sr, Biquad.LP, 450, 0.6, 0);
        hp = new Biquad(sr, Biquad.HP, 1200, 0.6, 0);
    }

    @Override
    public void setParams(float[] p) {
        g1 = 3f + p[0] * 97f;
        g2 = 2f + p[0] * 18f;
        tone = p[1];
        volume = p[2];
    }

    @Override
    public void process(float[] buf, int n) {
        for (int i = 0; i < n; i++) {
            float v = (float) Math.tanh(inHp.process(buf[i]) * g1);
            v = (float) Math.tanh(couple.process(v) * g2);
            float t = lp.process(v) * (1 - tone) + hp.process(v) * tone * 1.4f;
            buf[i] = t * volume * 1.4f;
        }
    }

    @Override
    public void reset() {}
}
