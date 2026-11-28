package dev.riffcraft.audio.dsp;

/** RAT 式失真：运放高增益（2–2000 倍）+ 二极管对地硬削波 + "filter" 低通（越大越暗）。参数：dist、filter、volume。 */
public final class RatDist implements Effect {
    private final Biquad hp, opLp, filter;
    private float gain = 50f, volume = 0.5f;

    public RatDist(float sr) {
        hp = new Biquad(sr, Biquad.HP, 60, 0.707, 0);
        opLp = new Biquad(sr, Biquad.LP, 8000, 0.707, 0);      // 运放带宽限制
        filter = new Biquad(sr, Biquad.LP, 18000, 0.707, 0);
    }

    @Override
    public void setParams(float[] p) {
        gain = (float) (2 * Math.pow(1000, p[0]));
        filter.set(Biquad.LP, 18000 * Math.pow(600.0 / 18000.0, p[1]), 0.707, 0);
        volume = p[2];
    }

    @Override
    public void process(float[] buf, int n) {
        for (int i = 0; i < n; i++) {
            float v = opLp.process(hp.process(buf[i]) * gain);
            v = Math.max(-1.2f, Math.min(1.2f, v));            // 二极管硬削波（再由 tanh 圆一点角）
            v = (float) Math.tanh(v);
            buf[i] = filter.process(v) * volume * 1.2f;
        }
    }

    @Override
    public void reset() {}
}
