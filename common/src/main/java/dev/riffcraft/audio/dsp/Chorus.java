package dev.riffcraft.audio.dsp;

/**
 * 模拟合唱，按 CE-2 的公开电路分析搭：预加重（410 Hz – 2.34 kHz 抬 15 dB）→ 6.6 kHz 三阶低通 → 斗链延迟（BBD）
 * → 6.9 kHz 三阶低通 → 去加重 → 与干声混合。LFO 是磨圆的三角波，所以音高来回偏移得均匀、不"晕"。
 * 参数：rate（到 3.5 Hz）、depth、mix（满 = 干湿各半，和原电路一样）。
 */
public final class Chorus implements Effect {
    private final float sr;
    private final float[] line;
    private final Biquad pre, aa1, rec1, de;
    private final double aaA, recA, smoothA;
    private int w;
    private double phase, aa, rec, lfo;
    private float rate = 0.8f, depth = 0.5f, mix = 0.5f;

    public Chorus(float sr) {
        this.sr = sr;
        line = new float[(int) (sr * 0.02f) + 8];
        pre = new Biquad(sr, Biquad.HIGHSHELF, 980, .6, 15);
        de = new Biquad(sr, Biquad.HIGHSHELF, 980, .6, -15);
        aa1 = new Biquad(sr, Biquad.LP, 6600, 1, 0);
        rec1 = new Biquad(sr, Biquad.LP, 6900, 1, 0);
        aaA = 1 - Math.exp(-2 * Math.PI * 6600 / sr);
        recA = 1 - Math.exp(-2 * Math.PI * 6900 / sr);
        smoothA = 1 - Math.exp(-2 * Math.PI * 72 / sr);
    }

    @Override
    public void setParams(float[] p) {
        rate = 0.1f + p[0] * 3.4f;
        depth = p[1];
        mix = p[2];
    }

    @Override
    public void process(float[] buf, int n) {
        double inc = rate / sr;
        int len = line.length;
        double center = .0052 * sr, swing = depth * .0024 * sr;
        for (int i = 0; i < n; i++) {
            float x = buf[i];
            aa += aaA * (pre.run(x) - aa);
            double v = aa1.run(aa);
            line[w] = (float) (1.6 * Math.tanh(v / 1.6));                    // BBD 余量有限，大音量时略微变暖
            phase += inc;
            if (phase >= 1) phase -= 1;
            lfo += smoothA * ((phase < .5 ? 4 * phase - 1 : 3 - 4 * phase) - lfo);
            double wet = Lines.read(line, w, center + swing * lfo);
            rec += recA * (wet - rec);
            wet = de.run(rec1.run(rec));
            buf[i] = (float) (x * (1 - .3 * mix) + wet * mix * .7);
            w = w + 1 == len ? 0 : w + 1;
        }
    }

    @Override
    public void reset() {
        java.util.Arrays.fill(line, 0f);
        w = 0;
        aa = rec = 0;
        pre.reset(); aa1.reset(); rec1.reset(); de.reset();
    }
}
