package dev.riffcraft.audio.dsp;

/**
 * 撞电源的限幅（上下幅度可以不同），带一阶反导数抗混叠：输出 = 两个采样之间限幅曲线的平均值，
 * 硬削波产生的混叠比逐点计算低 15 dB 以上。knee 是开始弯的位置（0 = 整条都是 tanh，0.7 = 接近硬削波）。
 */
final class SoftRail {
    private final double pos, neg, knee, w;
    private double x0, f0;

    SoftRail(double pos, double neg, double knee) {
        this.pos = pos;
        this.neg = neg;
        this.knee = knee;
        w = 1 - knee;
    }

    private double curve(double x) {
        double lim = x < 0 ? neg : pos, a = Math.abs(x) / lim;
        if (a <= knee) return x;
        double y = lim * (knee + w * Math.tanh((a - knee) / w));
        return x < 0 ? -y : y;
    }

    /** curve 的原函数。 */
    private double area(double x) {
        double lim = x < 0 ? neg : pos, a = Math.abs(x) / lim;
        if (a <= knee) return .5 * x * x;
        double z = (a - knee) / w, lnCosh = z + (z > 18 ? 0 : Math.log(1 + Math.exp(-2 * z))) - 0.6931471805599453;
        return lim * lim * (.5 * knee * knee + knee * (a - knee) + w * w * lnCosh);
    }

    double process(double x) {
        double f = area(x), d = x - x0;
        double y = Math.abs(d) > 1e-5 ? (f - f0) / d : curve(.5 * (x + x0));
        x0 = x;
        f0 = f;
        return y;
    }

    void reset() { x0 = f0 = 0; }
}
