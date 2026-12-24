package dev.riffcraft.audio.dsp;

/**
 * 模拟斗链延迟：进出各一道低通，每重复一次就再过一遍，所以越往后越暗、越远；回路里有轻微饱和和很小的抖动。
 * 旋钮：TIME / FEEDBACK / MIX。
 */
public final class Delay implements Effect {
    private final float sr;
    private final float[] line;
    private int write;
    private double timeSamples, targetSamples, phase;
    private float feedback = 0.35f, mix = 0.35f;
    private final Biquad in, outLp, lowCut;

    public Delay(float sr) {
        this.sr = sr;
        this.line = new float[(int) (sr * 1.2f) + 4];
        in = new Biquad(sr, Biquad.LP, 4200, 0.75, 0);
        outLp = new Biquad(sr, Biquad.LP, 4600, 0.65, 0);
        lowCut = new Biquad(sr, Biquad.HP, 110, 0.6, 0);
        targetSamples = timeSamples = sr * 0.35;
    }

    @Override
    public void setParams(float[] p) {
        targetSamples = (0.04 + p[0] * 0.96) * sr;
        feedback = p[1] * 0.98f;
        mix = p[2];
    }

    @Override
    public void process(float[] buf, int n) {
        int len = line.length;
        double inc = 2 * Math.PI * .45 / sr, wow = .00012 * sr;
        for (int i = 0; i < n; i++) {
            timeSamples += (targetSamples - timeSamples) * 0.0004;           // 平滑改变时间，像模拟延迟那样"变调"
            phase += inc;
            if (phase > 2 * Math.PI) phase -= 2 * Math.PI;
            double delayed = outLp.run(Lines.read(line, write, timeSamples + wow * Math.sin(phase)));
            float x = buf[i];
            double v = in.run(x + lowCut.run(delayed) * feedback);
            write = write + 1 == len ? 0 : write + 1;
            line[write] = (float) (.9 * Math.tanh(v / .9));
            buf[i] = (float) (x + delayed * mix * 1.2);
        }
    }

    @Override
    public void reset() {
        java.util.Arrays.fill(line, 0);
        in.reset(); outLp.reset(); lowCut.reset();
    }
}
