package dev.riffcraft.audio.dsp;

/**
 * 橙色失真，按 DS-1 的公开电路搭：晶体管前级先放大约 35 dB 并不对称地撞电源 → 运放放大（DIST）→ 二极管对地硬削波
 * → 低通 234 Hz 与高通约 1 kHz 按 TONE 混合（中间自然凹陷）。旋钮：DIST / TONE / LEVEL。
 */
public final class Distortion implements Effect {
    private final Oversampler os;
    private final Circuit in, amp, clip;
    private final SoftRail boost = new SoftRail(2.6, 4.4, .2), rail = new SoftRail(4.2, 4.2, .7);
    private final Oversampler.Stage stage;
    private float dist = -1, toneV = -1, level = 0.45f;

    public Distortion(float sr) {
        os = new Oversampler(sr, 8);
        double osr = sr * 8;
        in = new Circuit(osr).c(1, 2, 47e-9).r(2, 0, 100e3).r(2, 3, 10e3).c(3, 0, 1e-9).build(3);
        amp = new Circuit(osr);
        clip = new Circuit(osr);
        stage = v -> {
            double b = boost.process(in.process(v) * 56);                    // 晶体管前级：上下能走的幅度不一样
            return clip.process(rail.process(amp.process(b)));
        };
        setParams(new float[]{0.6f, 0.5f, 0.45f});
    }

    @Override
    public void setParams(float[] p) {
        level = p[2];
        if (p[0] != dist) {
            dist = p[0];
            amp.begin().c(1, 2, 68e-9).r(2, 0, 100e3).op(2, 3, 4)
                    .r(4, 3, 200 + 100e3 * Pots.clamp(dist)).c(4, 3, 100e-12).r(3, 5, 4.7e3).c(5, 0, .47e-6).build(4);
        }
        if (p[1] != toneV) {
            toneV = p[1];
            double t = .01 + .98 * toneV;
            clip.begin().r(1, 2, 2.2e3).c(2, 0, 10e-9)
                    .diodes(2, 0, Pots.IS, Pots.NVT, Pots.IS, Pots.NVT)
                    .r(2, 3, 6.8e3).c(3, 0, .1e-6).c(2, 4, 22e-9).r(4, 0, 6.8e3)
                    .r(3, 5, 20e3 * t).r(5, 4, 20e3 * (1 - t)).r(5, 0, 100e3).build(5);
        }
    }

    @Override
    public void process(float[] buf, int n) {
        double g = Pots.audio(level) * 5 / Pots.VOLTS * 2;
        for (int i = 0; i < n; i++) buf[i] = (float) (os.process(buf[i] * Pots.VOLTS, stage) * g);
    }

    @Override
    public void reset() { os.reset(); in.reset(); amp.reset(); clip.reset(); boost.reset(); rail.reset(); }
}
