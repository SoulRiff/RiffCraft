package dev.riffcraft.audio.dsp;

/** 降噪效果器：峰值包络 + 迟滞（关门阈值低 3 dB），开门约 1 ms，关门按 decay（20–500 ms）；关门时衰减 range。参数：threshold、decay、range。 */
public final class PedalGate implements Effect {
    private final float sr, envRel, openCoef;
    private float env, gain, thr = 0.003f, closeCoef, floor;
    private boolean open;

    public PedalGate(float sr) {
        this.sr = sr;
        envRel = (float) Math.exp(-1.0 / (sr * 0.05));
        openCoef = (float) Math.exp(-1.0 / (sr * 0.001));
        setParams(new float[]{0.4f, 0.2f, 1f});
        gain = floor;
    }

    @Override
    public void setParams(float[] p) {
        thr = (float) Math.pow(10, (-70 + p[0] * 50) / 20);        // −70…−20 dB
        closeCoef = (float) Math.exp(-1.0 / (sr * (0.02 + p[1] * 0.48)));
        floor = 1f - p[2];
    }

    @Override
    public void process(float[] buf, int n) {
        float closeThr = thr * 0.7f;
        for (int i = 0; i < n; i++) {
            float a = Math.abs(buf[i]);
            env = a > env ? a : envRel * env + (1 - envRel) * a;
            if (!open && env > thr) open = true;
            else if (open && env < closeThr) open = false;
            float target = open ? 1f : floor, c = open ? openCoef : closeCoef;
            gain = c * gain + (1 - c) * target;
            buf[i] *= gain;
        }
    }

    @Override
    public void reset() { env = 0; open = false; gain = floor; }
}
