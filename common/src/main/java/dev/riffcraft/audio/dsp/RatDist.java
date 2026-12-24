package dev.riffcraft.audio.dsp;

/**
 * RAT 式失真，按公开电路搭：LM308 高增益放大（增益带宽积只有约 1 MHz，开大时高频自己掉下去；转换速率 0.3 V/µs，
 * 波形上升沿被拉斜，所以颗粒粗但不刺）→ 1k 限流 → 二极管对地硬削波 → 反向的 FILTER 低通。
 * 参数：dist、filter（越大越暗）、volume。
 */
public final class RatDist implements Effect {
    private final Oversampler os;
    private final Circuit amp, clip;
    private final Oversampler.Stage stage;
    private final SoftRail rail = new SoftRail(4.1, 4.1, .7);
    private final double slew;
    private float dist = -1, filter = -1, volume = 0.5f;
    private double last;

    public RatDist(float sr) {
        os = new Oversampler(sr, 8);
        double osr = sr * 8;
        amp = new Circuit(osr);
        clip = new Circuit(osr);
        slew = 0.3e6 / osr;
        stage = v -> {
            double y = rail.process(amp.process(v));
            last += slew * Math.tanh((y - last) / slew);       // 差分输入级的饱和是圆滑的
            return clip.process(last);
        };
        setParams(new float[]{0.55f, 0.4f, 0.5f});
    }

    @Override
    public void setParams(float[] p) {
        volume = p[2];
        if (p[0] != dist) {
            dist = p[0];
            // 运放用"跨导 + 积分电容"表示：增益带宽积 = gm / (2πC) = 1 MHz
            double c = 30e-12, gm = 2 * Math.PI * 1e6 * c;
            amp.begin().c(1, 2, 22e-9).r(2, 0, 1e6).r(2, 7, 1e3).c(7, 0, 1e-9)
                    .gm(0, 4, 7, 3, gm).c(4, 0, c).r(4, 0, 1e9)
                    .op(4, 5, 5)                                             // 输出缓冲
                    .r(5, 3, 100 + 100e3 * Pots.audio(dist)).c(5, 3, 100e-12)
                    .r(3, 6, 47).c(6, 0, 2.2e-6).r(3, 8, 560).c(8, 0, 4.7e-6).build(5);
        }
        if (p[1] != filter) {
            filter = p[1];
            clip.begin().c(1, 2, 4.7e-6).r(2, 3, 1e3)
                    .diodes(3, 0, Pots.IS, Pots.NVT, Pots.IS, Pots.NVT)
                    .r(3, 4, 1.5e3 + 100e3 * Pots.audio(filter)).c(4, 0, 3.3e-9).r(4, 0, 1e6).build(4);
        }
    }

    @Override
    public void process(float[] buf, int n) {
        double g = Pots.audio(volume) * 2.3 / Pots.VOLTS * 2;
        for (int i = 0; i < n; i++) buf[i] = (float) (os.process(buf[i] * Pots.VOLTS, stage) * g);
    }

    @Override
    public void reset() { os.reset(); amp.reset(); clip.reset(); rail.reset(); last = 0; }
}
