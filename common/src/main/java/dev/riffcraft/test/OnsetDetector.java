package dev.riffcraft.test;

/**
 * 起音检测（纯逻辑、零分配）：先要有至少 silence 个帧低于 quiet 电平（threshold/4），然后第一个绝对值 ≥ threshold 的帧
 * 算一次起音；之后 refractory 个帧内不再报（咔哒的余振、琴箱的尾巴不会被当成新的起音）。
 * 解码后的起音不是一步到位的：从 quiet 爬到 threshold 之间的"上升沿"最多容忍 {@link #ATTACK_MS} ms，不算破坏静音。
 * 输入是交错的多声道块（取各声道绝对值的最大值）。
 */
public final class OnsetDetector {
    private final float threshold, quiet;
    /** 上升沿（quiet ≤ 电平 < threshold）最长多久仍算"静音之后的起音"。 */
    public static final double ATTACK_MS = 5.0;
    private final int silenceFrames, refractoryFrames, channels, attackFrames;
    private long quietRun;
    private int attack;
    private long refractoryLeft;

    public OnsetDetector(float sampleRate, int channels, float threshold, double silenceMs, double refractoryMs) {
        this.channels = Math.max(1, channels);
        this.threshold = threshold;
        this.quiet = threshold * 0.25f;
        this.silenceFrames = (int) Math.round(sampleRate * silenceMs / 1000.0);
        this.refractoryFrames = (int) Math.round(sampleRate * refractoryMs / 1000.0);
        this.attackFrames = (int) Math.round(sampleRate * ATTACK_MS / 1000.0);
        this.quietRun = silenceFrames;   // 开头当作已经静了很久
    }

    /** 处理一块 frames 帧；返回第一个起音的帧下标，没有返回 −1。 */
    public int process(float[] interleaved, int frames) {
        int found = -1;
        for (int f = 0; f < frames; f++) {
            float m = 0f;
            int base = f * channels;
            for (int c = 0; c < channels; c++) {
                float v = Math.abs(interleaved[base + c]);
                if (v > m) m = v;
            }
            if (refractoryLeft > 0) refractoryLeft--;
            if (m >= threshold) {
                if (found < 0 && quietRun >= silenceFrames && attack <= attackFrames && refractoryLeft == 0) {
                    found = f;
                    refractoryLeft = refractoryFrames;
                }
                quietRun = 0;
                attack = 0;
            } else if (m >= quiet) {
                if (++attack > attackFrames) quietRun = 0;   // 一直在中间电平：不算静音
            } else {
                attack = 0;
                quietRun++;
            }
        }
        return found;
    }
}
