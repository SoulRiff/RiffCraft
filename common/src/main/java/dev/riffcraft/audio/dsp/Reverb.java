package dev.riffcraft.audio.dsp;

/**
 * 板式 / 厅堂混响：预延迟 → 4 级扩散（把音头打散，不会"哒哒"响）→ 8 条互相反馈的延迟线（哈达玛矩阵，回声密度涨得快、没有金属声），
 * 其中 4 条长度缓慢摆动，消掉固定的共鸣。高频比低频衰减快，和真房间一样。旋钮：DECAY / TONE / MIX。
 */
public final class Reverb implements Effect {
    private static final double[] MS = {31.71, 37.11, 40.23, 44.14, 50.47, 56.33, 61.79, 67.93};
    private static final double[] DIFF_MS = {4.771, 3.595, 12.73, 9.307};
    private static final double[] DIFF_G = {.72, .72, .6, .6};

    private final float sr;
    private final float[][] line = new float[8][], diff = new float[4][];
    private final float[] pre;
    private final int[] at = new int[8], diffAt = new int[4];
    private final double[] len = new double[8], gain = new double[8], lp = new double[8], hp = new double[8], v = new double[8];
    private final Biquad inHp, inLp;
    private int preAt;
    private double phase, damp = .5, hpA;
    private float decay = -1, tone = -1, mix = 0.3f;

    public Reverb(float sr) {
        this.sr = sr;
        for (int i = 0; i < 8; i++) {
            len[i] = MS[i] * sr / 1000;
            line[i] = new float[(int) len[i] + 40];
        }
        for (int i = 0; i < 4; i++) diff[i] = new float[(int) (DIFF_MS[i] * sr / 1000)];
        pre = new float[(int) (.014 * sr)];
        inHp = new Biquad(sr, Biquad.HP, 170, .6, 0);
        inLp = new Biquad(sr, Biquad.LP, 7000, .6, 0);
        hpA = 2 * Math.PI * 90 / sr;
        setParams(new float[]{.5f, .5f, .3f});
    }

    @Override
    public void setParams(float[] p) {
        mix = p[2];
        if (p[0] != decay) {
            decay = p[0];
            double t60 = .6 * Math.pow(14, Math.pow(Pots.clamp(decay), 1.6));   // 0.6–8.4 秒
            for (int i = 0; i < 8; i++) gain[i] = Math.pow(10, -3 * len[i] / sr / t60) * Math.sqrt(.125);
        }
        if (p[1] != tone) {
            tone = p[1];
            damp = 1 - Math.exp(-2 * Math.PI * 1300 * Math.pow(8, Pots.clamp(tone)) / sr);
            inLp.set(Biquad.LP, 3500 * Math.pow(3, Pots.clamp(tone)), .6, 0);
        }
    }

    @Override
    public void process(float[] buf, int n) {
        double inc = 2 * Math.PI * .7 / sr;
        for (int s = 0; s < n; s++) {
            float dry = buf[s];
            double x = pre[preAt];
            pre[preAt] = (float) inLp.run(inHp.run(dry));
            preAt = preAt + 1 == pre.length ? 0 : preAt + 1;
            for (int i = 0; i < 4; i++) {
                float[] b = diff[i];
                int a = diffAt[i];
                double d = b[a], w = x - DIFF_G[i] * d;
                b[a] = (float) w;
                x = d + DIFF_G[i] * w;
                diffAt[i] = a + 1 == b.length ? 0 : a + 1;
            }
            phase += inc;
            if (phase > 2 * Math.PI) phase -= 2 * Math.PI;
            double sn = Math.sin(phase) * 6, cs = Math.cos(phase) * 6, out = 0;
            for (int i = 0; i < 8; i++) {
                double m = i == 1 ? sn : i == 3 ? cs : i == 4 ? -sn : i == 6 ? -cs : 0;
                double y = m == 0 ? line[i][wrap(at[i] - (int) len[i], line[i].length)] : Lines.read(line[i], at[i], len[i] + m);
                lp[i] += damp * (y - lp[i]);
                hp[i] += hpA * (lp[i] - hp[i]);
                double q = lp[i] - hp[i];
                out += (i & 1) == 0 ? q : -q;
                v[i] = q * gain[i];
            }
            for (int h = 1; h < 8; h <<= 1)                                   // 快速哈达玛变换：每条线的输出均匀分给所有线
                for (int i = 0; i < 8; i += h << 1)
                    for (int j = i; j < i + h; j++) { double a = v[j], b = v[j + h]; v[j] = a + b; v[j + h] = a - b; }
            for (int i = 0; i < 8; i++) {
                int a = at[i] = at[i] + 1 == line[i].length ? 0 : at[i] + 1;
                double w = v[i] + ((i & 2) == 0 ? x : -x) * .25;
                line[i][a] = (float) (w < 1e-20 && w > -1e-20 ? 0 : w);
            }
            buf[s] = (float) (dry * (1 - mix * .5) + out * mix * .9);
        }
    }

    private static int wrap(int i, int len) { return i < 0 ? i + len : i; }

    @Override
    public void reset() {
        for (float[] b : line) java.util.Arrays.fill(b, 0f);
        for (float[] b : diff) java.util.Arrays.fill(b, 0f);
        java.util.Arrays.fill(pre, 0f);
        java.util.Arrays.fill(lp, 0);
        java.util.Arrays.fill(hp, 0);
        inHp.reset(); inLp.reset();
    }
}
