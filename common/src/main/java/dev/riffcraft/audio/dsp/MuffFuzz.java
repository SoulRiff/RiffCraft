package dev.riffcraft.audio.dsp;

/**
 * Big Muff 式法兹，按公开电路搭：输入级 → SUSTAIN → 两级"反馈里有二极管"的晶体管放大（每级都削一次，所以延音特别长、特别滑）
 * → 低通 408 Hz / 高通约 1.8 kHz 的音色网络（1 kHz 附近凹陷）→ 音量。参数：sustain、tone、volume。
 */
public final class MuffFuzz implements Effect {
    private final Oversampler os;
    private final Circuit boost, clip1, clip2, tone;
    private final Oversampler.Stage stage;
    private double sustain;
    private float sus = -1, toneV = -1, volume = 0.5f;

    public MuffFuzz(float sr) {
        os = new Oversampler(sr);
        double osr = sr * Oversampler.OS;
        boost = transistor(new Circuit(osr), 1e-6, 39e3, 47e3, 100, 9.1e3, false);
        clip1 = transistor(new Circuit(osr), 1e-7, 10e3, 100e3, 150, 9.1e3, true);
        clip2 = transistor(new Circuit(osr), 1e-7, 10e3, 100e3, 150, 11e3, true);
        tone = new Circuit(osr);
        stage = v -> tone.process(clip2.process(clip1.process(Pots.rail(boost.process(v), 4) * sustain)));
        setParams(new float[]{0.6f, 0.5f, 0.5f});
    }

    /** 共射放大：输入电容、串联电阻、基极对地电阻、发射极电阻、集电极负载；集电极到基极有 470k、470 pF 和（削波级）串着 1 µF 的二极管对。 */
    private static Circuit transistor(Circuit c, double cin, double rin, double rb, double re, double rc, boolean diodes) {
        double gm = 1 / (re + 55);                                           // 55 Ω ≈ 0.45 mA 时发射结自己的电阻
        c.begin().c(1, 2, cin).r(2, 3, rin).r(3, 0, rb).r(3, 0, 450 / gm)
                .gm(4, 0, 3, 0, gm).r(4, 0, rc).r(4, 3, 470e3).c(4, 3, 470e-12);
        if (diodes) c.c(4, 5, 1e-6).diodes(5, 3, Pots.IS, Pots.NVT, Pots.IS, Pots.NVT);
        return c.build(4);
    }

    @Override
    public void setParams(float[] p) {
        volume = p[2];
        if (p[0] != sus) {
            sus = p[0];
            sustain = .01 + .99 * Pots.clamp(sus);
        }
        if (p[1] != toneV) {
            toneV = p[1];
            double t = .005 + .99 * toneV;
            tone.begin().r(1, 2, 39e3).c(2, 0, 10e-9).c(1, 3, 3.9e-9).r(3, 0, 22e3)
                    .r(2, 4, 100e3 * t).r(4, 3, 100e3 * (1 - t)).r(4, 0, 470e3).build(4);
        }
    }

    @Override
    public void process(float[] buf, int n) {
        double g = Pots.audio(volume) * 9 / Pots.VOLTS * 2;
        for (int i = 0; i < n; i++) buf[i] = (float) (os.process(buf[i] * Pots.VOLTS, stage) * g);
    }

    @Override
    public void reset() { os.reset(); boost.reset(); clip1.reset(); clip2.reset(); tone.reset(); }
}
