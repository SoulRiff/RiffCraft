package dev.riffcraft.audio.dsp;

/** 橙色失真（DS 风格）：高增益不对称硬削波，带中频凹陷的音色旋钮。旋钮：DIST / TONE / LEVEL。 */
public final class Distortion implements Effect {
    private final Biquad pre, aa1, aa2, lowBranch, highBranch, outHp;
    private float dist = 0.6f, toneV = 0.5f, level = 0.45f;

    public Distortion(float sr) {
        pre = new Biquad(sr, Biquad.HP, 120, 0.707, 0);
        aa1 = new Biquad(sr, Biquad.LP, 7000, 0.707, 0);
        aa2 = new Biquad(sr, Biquad.LP, 7000, 0.707, 0);
        lowBranch = new Biquad(sr, Biquad.LP, 550, 0.707, 0);
        highBranch = new Biquad(sr, Biquad.HP, 1100, 0.707, 0);
        outHp = new Biquad(sr, Biquad.HP, 60, 0.707, 0);
    }

    @Override
    public void setParams(float[] p) { dist = p[0]; toneV = p[1]; level = p[2]; }

    @Override
    public void process(float[] buf, int n) {
        float gain = 8f + dist * dist * 400f;
        float outGain = level * level * 1.6f;
        for (int i = 0; i < n; i++) {
            float v = pre.process(buf[i]) * gain;
            // 不对称削波：正半周更硬，负半周略软
            v = v > 0 ? Math.min(v, 1f) : (float) Math.tanh(v * 0.8f);
            v = aa2.process(aa1.process(v));
            float y = lowBranch.process(v) * (1f - toneV) + highBranch.process(v) * toneV * 1.4f;
            buf[i] = outHp.process(y) * outGain;
        }
    }
}
