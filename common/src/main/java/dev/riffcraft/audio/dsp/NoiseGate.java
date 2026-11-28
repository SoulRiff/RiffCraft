package dev.riffcraft.audio.dsp;

/**
 * 输入端噪声门（音频设置里的门限，不是效果器）：峰值包络低于门限时把增益慢慢关到 0。
 * 门限 ≤ −99 dB 表示关闭。（2026-11-27 按已编译的类原样恢复。）
 */
public final class NoiseGate {
    private final float attack;
    private final float release;
    private float env;
    private float gainState = 1f;
    private float threshold;

    public NoiseGate(float sampleRate) {
        attack = (float) Math.exp(-1.0 / (sampleRate * 0.001));
        release = (float) Math.exp(-1.0 / (sampleRate * 0.08));
    }

    public void setThresholdDb(double db) {
        threshold = db <= -99.0 ? 0f : (float) Math.pow(10.0, db / 20.0);
    }

    public void process(float[] buf, int n) {
        if (threshold <= 0f) return;
        for (int i = 0; i < n; i++) {
            float a = Math.abs(buf[i]);
            env = a > env ? a : env * 0.9995f + a * 5.0E-4f;
            float target = env > threshold ? 1f : 0f;
            gainState = target > gainState
                    ? target + (gainState - target) * attack
                    : target + (gainState - target) * release;
            buf[i] *= gainState;
        }
    }
}
