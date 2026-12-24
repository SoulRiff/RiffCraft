package dev.riffcraft.audio.dsp;

/**
 * 电子管箱头 + 箱体。每款都按同类真箱头的公开电路搭：
 * 输入 → [4 倍过采样：三极管前级（{@link Triode}）、级间分压和亮音电容、无源音色网络（{@link Circuit}）、推挽功放（{@link PowerAmp}）]
 * → 喇叭阻抗 / 临场感 → 箱体脉冲响应（{@link CabinetIr}）。
 * 音色旋钮是真的无源网络：三个旋钮互相牵动，全开也有中频凹陷，和真箱头的手感一样。
 * 参数：增益、低音、中音、高音、第 5 旋钮（临场感 / 弹簧混响 / Cut）、总音量（0-1）。
 */
public final class AmpSim implements dev.riffcraft.api.AmpProcessor {
    private static final java.util.Set<Float> WARMED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private final float sr;
    private final double osr;
    private final Oversampler os;
    private final Oversampler.Stage chain = this::tubes;
    private final PowerAmp power;
    private final Biquad resonance, presence, impedance;
    private final CabinetIr cab = new CabinetIr();
    private final Spring spring;

    private AmpVoicing voicing = AmpVoicing.BRIT;
    private Triode t0, t1, t2, t3;
    private Circuit gainNet, net1, net2, tone;
    private final SoftRail follower = new SoftRail(70, 120, .3);
    private int cabinets = 1;
    private double drive, out, reverbMix;
    private final float[] p6 = {0.6f, 0.5f, 0.55f, 0.6f, 0.5f, 0.4f};
    private final float[] built = new float[6];

    public AmpSim(float sr) {
        this.sr = sr;
        osr = sr * Oversampler.OS;
        os = new Oversampler(sr);
        power = new PowerAmp(osr);
        resonance = new Biquad(sr);
        presence = new Biquad(sr);
        impedance = new Biquad(sr);
        spring = new Spring(sr);
        setVoicing(AmpVoicing.BRIT);
    }

    /** 提前在后台把所有箱头的管子表和箱体响应算好，音频线程第一次用到时就不会卡。 */
    public static void warmUp(float sr) {
        if (!WARMED.add(sr)) return;
        Thread t = new Thread(() -> { for (AmpVoicing v : AmpVoicing.values()) new AmpSim(sr).setVoicing(v); }, "RiffCraft-AmpWarmUp");
        t.setDaemon(true);
        t.start();
    }

    public AmpVoicing voicing() { return voicing; }

    private Triode tube(double vb, double ra, double rk, double ck, double rs) { return new Triode(osr, vb, ra, rk, ck, rs, 22e-9, 1e6, 22000); }

    /** 级间分压：上臂电阻（可并高频旁路电容）、下臂电阻。 */
    private Circuit divider(double top, double bypass, double bottom) {
        Circuit c = new Circuit(osr).r(1, 2, top).r(2, 0, bottom).c(2, 0, 30e-12);
        if (bypass > 0) c.c(1, 2, bypass);
        return c.build(2);
    }

    /** 切换箱头：换管子工作点、级间网络、功放和箱体，随后按当前旋钮重算。 */
    public void setVoicing(AmpVoicing v) {
        voicing = v;
        t2 = t3 = null;
        net1 = net2 = null;
        gainNet = new Circuit(osr);
        tone = new Circuit(osr);
        switch (v) {
            case BRIT -> {                                    // 两级半：第二级是"冷削波"（阴极 10k），破音硬、紧、偏中高频
                t0 = tube(290, 100e3, 2700, .68e-6, 68e3);
                t1 = tube(290, 100e3, 10e3, 0, 220e3);
                net1 = divider(470e3, 220e-12, 470e3);
                t2 = tube(280, 100e3, 820, 0, 235e3);
                power.set(.2, .14);
            }
            case CLEAN_US -> {                                // 音色网络在第一级后面；余量大，声音松、亮
                t0 = tube(270, 100e3, 1500, 25e-6, 34e3);
                t1 = tube(270, 100e3, 1500, 25e-6, 100e3);
                net1 = divider(1.5e6, 0, 220e3);
                t2 = tube(270, 100e3, 1500, 25e-6, 200e3);
                power.set(.24, .07);
            }
            case CHIME -> {                                   // 第一级负载 220k；功放接近甲类、没有负反馈，早早压缩
                t0 = tube(280, 220e3, 1500, 25e-6, 34e3);
                t1 = tube(280, 100e3, 1500, 25e-6, 150e3);
                power.set(.5, .2);
            }
            case HIGH_GAIN -> {                               // 四级：第三级阴极 39k 极冷，延音长、低频紧
                t0 = tube(320, 220e3, 1800, 1e-6, 68e3);
                t1 = tube(320, 100e3, 1800, 1e-6, 220e3);
                net1 = divider(1.0e6, 150e-12, 470e3);
                t2 = tube(320, 100e3, 39e3, 0, 300e3);
                net2 = divider(330e3, 0, 470e3);
                t3 = tube(320, 100e3, 1800, 0, 200e3);
                power.set(.2, .17);
            }
            case THICK -> {                                   // 四级都偏热：削波圆，低中频厚
                t0 = tube(300, 220e3, 1500, 22e-6, 68e3);
                t1 = tube(300, 100e3, 1800, .68e-6, 220e3);
                net1 = divider(1.0e6, 0, 150e3);
                t2 = tube(300, 100e3, 2200, 0, 150e3);
                net2 = divider(1.0e6, 0, 220e3);
                t3 = tube(300, 100e3, 1500, 0, 200e3);
                power.set(.28, .2);
            }
        }
        // 喇叭阻抗：共振点和高频处阻抗升高，负反馈越少，功放在那里推得越多
        switch (v) {
            case BRIT -> { resonance.set(Biquad.PEAK, 82, 1.3, 5); impedance.set(Biquad.HIGHSHELF, 2600, .6, 3.5); }
            case CLEAN_US -> { resonance.set(Biquad.PEAK, 95, 1.0, 2); impedance.set(Biquad.HIGHSHELF, 3000, .6, 1.5); }
            case CHIME -> { resonance.set(Biquad.PEAK, 88, 1.1, 5); impedance.set(Biquad.HIGHSHELF, 2200, .6, 4.5); }
            case HIGH_GAIN -> { resonance.set(Biquad.PEAK, 82, 1.1, 6); impedance.set(Biquad.HIGHSHELF, 2400, .6, 2.5); }
            case THICK -> { resonance.set(Biquad.PEAK, 95, .9, 3.5); impedance.set(Biquad.HIGHSHELF, 2600, .6, 1); }
        }
        cab.set(CabinetIr.of(v, sr));
        built[0] = -1;
        setParams(p6);
    }

    @Override
    public void setCabinets(int n) { cabinets = n; }

    /**
     * 经典三旋钮无源音色网络（高音电容、斜率电阻、低音 / 中音电容）。
     * treble 是高音电位器的实际位置（美式用对数型，其余线性）；src 是前级输出阻抗：阴极跟随器约 1k，直接从板极取约 38k。
     */
    private void toneStack(float[] p, double treble, double src, double c1, double slope, double c2, double c3, double rt, double rb, double rm) {
        double t = .01 + .98 * treble, b = Pots.audio(p[1]), m = Pots.clamp(p[2]);
        tone.begin().r(1, 2, src).c(2, 3, c1).r(2, 4, slope).c(4, 5, c2)
                .r(3, 6, rt * (1 - t)).r(6, 5, rt * t)
                .r(5, 7, rb * b + 100).c(4, 8, c3)
                .r(7, 8, rm * (1 - m) + 10).r(8, 0, rm * m + 10)
                .r(6, 0, 1e6).build(6);
    }

    /** 增益电位器：上端串联电阻、跨在上半段的亮音电容（开小时更亮，开大后自然失效）。 */
    private void gainPot(double g, double coupling, double series, double pot, double bright) {
        double a = .0015 + .9985 * g;
        gainNet.begin().c(1, 2, coupling).r(2, 3, series).r(3, 4, pot * (1 - a)).r(4, 0, pot * a);
        if (bright > 0) gainNet.c(3, 4, bright);
        gainNet.build(4);
    }

    @Override
    public void setParams(float[] p) {
        System.arraycopy(p, 0, p6, 0, Math.min(p.length, 6));
        if (java.util.Arrays.equals(p6, built)) return;       // 音频线程每块都会调用，旋钮没动就不重算
        System.arraycopy(p6, 0, built, 0, 6);
        double g = Pots.audio(p6[0]), m = Pots.audio(p6[5]), fifth = p6[4];
        reverbMix = 0;
        switch (voicing) {
            case BRIT -> {
                gainPot(g, 22e-9, 68e3, 1e6, 100e-12);
                toneStack(p6, p6[3], 1.3e3, 470e-12, 33e3, 22e-9, 22e-9, 220e3, 1e6, 25e3);
                presence.set(Biquad.HIGHSHELF, 3200, .6, fifth * 8 - 4);
                drive = m * .22;
                out = .225;
            }
            case CLEAN_US -> {
                gainPot(g, 47e-9, 1e3, 1e6, 0);
                toneStack(p6, Pots.audio(p6[3]), 38e3, 250e-12, 100e3, 100e-9, 47e-9, 250e3, 250e3, 10e3);
                presence.set(Biquad.HIGHSHELF, 5000, .6, 1.5);
                drive = m * .16;
                out = .37;
                reverbMix = fifth * fifth * .9;
            }
            case CHIME -> {
                gainPot(g, 1e-9, 1e3, 500e3, 100e-12);       // 原电路 500p 太薄，按常见改装加大
                toneStack(p6, p6[3], 1.3e3, 50e-12, 100e3, 22e-9, 22e-9, 1e6, 1e6, 22e3);
                presence.set(Biquad.HIGHSHELF, 1900, .55, 1 - fifth * 17);
                drive = m * .9;
                out = .3;
            }
            case HIGH_GAIN -> {
                gainPot(g, 4.7e-9, 330e3, 1e6, 500e-12);
                toneStack(p6, p6[3], 1.3e3, 500e-12, 47e3, 22e-9, 22e-9, 250e3, 250e3, 25e3);
                presence.set(Biquad.HIGHSHELF, 3000, .6, fifth * 9 - 5);
                drive = m * .19;
                out = .24;
            }
            case THICK -> {
                gainPot(g, 3.3e-9, 220e3, 1e6, 0);
                toneStack(p6, p6[3], 1.3e3, 560e-12, 39e3, 47e-9, 22e-9, 250e3, 500e3, 25e3);
                presence.set(Biquad.HIGHSHELF, 3500, .6, -1);
                drive = m * .24;
                out = .25;
                reverbMix = fifth * fifth * .8;
            }
        }
    }

    /** 过采样段里一个样本走过的路，单位是伏特。 */
    private double tubes(double v) {
        v = t0.process(v);
        switch (voicing) {
            case BRIT -> v = tone.process(follower.process(t2.process(net1.process(t1.process(gainNet.process(v))))));
            case CLEAN_US -> v = t2.process(net1.process(t1.process(gainNet.process(tone.process(v)))));
            case CHIME -> v = tone.process(follower.process(t1.process(gainNet.process(v))));
            default -> v = tone.process(follower.process(t3.process(net2.process(t2.process(net1.process(t1.process(gainNet.process(v))))))));
        }
        return power.process(v * drive);
    }

    @Override
    public void process(float[] buf, int n) {
        double level = out * (cabinets >= 2 ? 1.25 : 1), wet = reverbMix;
        for (int i = 0; i < n; i++) {
            double v = os.process(buf[i] * Pots.VOLTS, chain);
            if (wet > 0) v += spring.process(v) * wet;
            buf[i] = (float) (impedance.run(presence.run(resonance.run(v))) * level);
        }
        if (cabinets > 0) cab.process(buf, n);
    }

    @Override
    public void reset() {
        os.reset();
        for (Triode t : new Triode[]{t0, t1, t2, t3}) if (t != null) t.reset();
        for (Circuit c : new Circuit[]{gainNet, net1, net2, tone}) if (c != null) c.reset();
        follower.reset();
        power.reset();
        resonance.reset();
        presence.reset();
        impedance.reset();
        cab.reset();
        spring.reset();
    }
}
