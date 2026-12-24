package dev.riffcraft.audio.dsp;

/** 电位器曲线与电平约定。 */
final class Pots {
    /** 数字满刻度对应的电压：吉他用力扫弦约 0.3–0.6 V，对应 −16…−10 dBFS。 */
    static final double VOLTS = 2.0;
    /** 小信号硅二极管（1N914 / 1N4148）：饱和电流、n·Vt。 */
    static final double IS = 2.52e-9, NVT = 0.0453;

    private Pots() {}

    /** A 型（音频）曲线：转到一半约 15%。 */
    static double audio(double x) { return (Math.pow(32, clamp(x)) - 1) / 31; }

    static double clamp(double x) { return Math.max(0, Math.min(1, x)); }

    /** 平滑限幅：在 ±limit 处变平（运放撞到电源）。 */
    static double rail(double v, double limit) {
        double a = Math.abs(v) / limit;
        if (a < .7) return v;
        double y = .7 + .3 * Math.tanh((a - .7) / .3);
        return Math.copySign(y * limit, v);
    }
}
