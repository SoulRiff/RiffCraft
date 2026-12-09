package dev.riffcraft.test;

/**
 * 合成测试输入（纯逻辑、零分配）：静音 + 每 period 个样本一次的短正弦"咔哒"（默认 5 ms、2 kHz、−6 dBFS）。
 * 咔哒从相位 0 开始、不加窗，起音尽量陡。{@link #fill} 返回这一块里咔哒开始的样本下标（没有则 −1）。
 */
public final class ClickGenerator {
    private final long periodSamples;
    private final int clickSamples;
    private final double omega;
    private final float amp;
    private long pos;          // 自开始以来的样本数
    private long clicks;       // 已开始的咔哒数

    public ClickGenerator(float sampleRate, double clickHz, double clickMs, double freqHz, double dbfs) {
        periodSamples = Math.max(1, Math.round(sampleRate / clickHz));
        clickSamples = (int) Math.max(1, Math.min(periodSamples, Math.round(sampleRate * clickMs / 1000.0)));
        omega = 2 * Math.PI * freqHz / sampleRate;
        amp = (float) Math.pow(10, dbfs / 20.0);
    }

    public float amplitude() { return amp; }

    public int clickSamples() { return clickSamples; }

    public long periodSamples() { return periodSamples; }

    /** 已开始的咔哒数（下一个咔哒的序号）。 */
    public long clicks() { return clicks; }

    /** 覆盖写 out[0..n)。返回这一块里第一个咔哒开始处的下标，没有返回 −1。 */
    public int fill(float[] out, int n) {
        int start = -1;
        for (int i = 0; i < n; i++) {
            long ph = (pos + i) % periodSamples;
            if (ph == 0) {
                if (start < 0) start = i;
                clicks++;
            }
            out[i] = ph < clickSamples ? amp * (float) Math.sin(omega * ph) : 0f;
        }
        pos += n;
        return start;
    }
}
