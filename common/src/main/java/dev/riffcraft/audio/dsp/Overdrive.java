package dev.riffcraft.audio.dsp;

/**
 * 绿色过载，按 TS808 的公开电路搭：运放反馈回路里的二极管削波（4.7k + 47n 只放大 720 Hz 以上，低音几乎不失真）
 * → 723 Hz 低通 → 有源音色 → 音量。干净信号总有一份叠在里面，这是它"有拨弦感"的原因。
 * 旋钮：DRIVE / TONE / LEVEL。
 */
public final class Overdrive implements Effect {
    private final Oversampler os;
    private final Circuit clip, tone;
    private final Oversampler.Stage stage;
    private float drive = -1, toneV = -1, level = 0.5f;

    public Overdrive(float sr) {
        os = new Oversampler(sr);
        clip = new Circuit(sr * Oversampler.OS);
        tone = new Circuit(sr * Oversampler.OS);
        stage = v -> tone.process(Pots.rail(clip.process(v), 4.2));
        setParams(new float[]{0.5f, 0.5f, 0.5f});
    }

    @Override
    public void setParams(float[] p) {
        level = p[2];
        if (p[0] != drive) {
            drive = p[0];
            clip.begin().c(1, 2, 1e-6).r(2, 0, 10e3)                         // 输入耦合
                    .op(2, 3, 4).r(3, 5, 4.7e3).c(5, 0, 47e-9)
                    .r(3, 4, 51e3 + 500e3 * Pots.audio(drive)).c(3, 4, 51e-12)
                    .diodes(4, 3, Pots.IS, Pots.NVT, Pots.IS, Pots.NVT).build(4);
        }
        if (p[1] != toneV) {
            toneV = p[1];
            double t = .02 + .96 * toneV;
            tone.begin().r(1, 2, 1e3).c(2, 0, .22e-6).r(2, 0, 10e3)
                    .op(2, 3, 4).r(4, 3, 1e3)
                    .r(2, 5, 20e3 * t).r(5, 3, 20e3 * (1 - t)).r(5, 6, 220).c(6, 0, .22e-6).build(4);
        }
    }

    @Override
    public void process(float[] buf, int n) {
        double g = Pots.audio(level) * 3.2 / Pots.VOLTS * 2;
        for (int i = 0; i < n; i++) buf[i] = (float) (os.process(buf[i] * Pots.VOLTS, stage) * g);
    }

    @Override
    public void reset() { os.reset(); clip.reset(); tone.reset(); }
}
