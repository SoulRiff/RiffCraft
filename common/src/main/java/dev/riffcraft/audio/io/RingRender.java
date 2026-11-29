package dev.riffcraft.audio.io;

/**
 * 输出回调从环形缓冲取一块（只在输出线程用；零分配、无锁）：硬裁剪（{@link RingTrim}）→ 取数闸门（{@link JitterGate}）
 * → 时钟漂移纠正 → {@link Declick} 去爆音。CoreAudio 输出回调用它；纯逻辑，可单独测试。
 *
 * <p>漂移纠正（按比例）：输入、输出是两个时钟时积压会慢慢涨或跌。每个窗口（约 128 块，取输入块周期的整数倍）
 * 统计取数前积压的<b>平均值</b>（偶尔一个回调晚到只让平均值动一两个样本）。开始播放（或裁剪/欠载）后第一个窗口的平均值
 * 当作正常水位。之后偏离超过 max(32, frames/4) 时，按 偏离 / {@value #GAIN_BLOCKS} 的速率（每块最多 0.5 个样本）纠正：
 * 累加到 1 个样本就在那一块多读 1 个、把中间相邻两个合成一个（或少读 1 个、插一个插值样本）。稳态时纠正速率正好等于
 * 实际漂移（0.1% 的偏差 ≈ 每 8 块纠正 1 个样本），不会连续每块都纠正，音高几乎不动。
 * 积压稳定的干净音频永远不会触发（与以前逐位相同、延迟不变）。
 */
public final class RingRender {
    static final int WINDOW = 128;
    /** 偏离多少样本时每块纠正 1 个样本（比例系数的倒数）。 */
    static final int GAIN_BLOCKS = 256;
    static final double MAX_RATE = 0.5;

    private final Declick declick;
    private final JitterGate jitter = new JitterGate();
    private final float[] tmp;
    private long winSum;
    private int winCount;
    private double ref = Double.NaN, rate, acc;
    private int underruns, drops, driftDrops, driftDups;

    public RingRender(double sampleRate, int maxFrames) {
        declick = new Declick(sampleRate);
        tmp = new float[Math.max(maxFrames + 1, declick.fade())];
    }

    /** 往 out[0..frames) 填一块。 */
    public void render(FloatRing ring, float[] out, int frames, int inIo, int outIo) {
        int drop = RingTrim.framesToDrop(ring.available(), frames, inIo, outIo);
        if (drop > 0) {
            int k = Math.min(drop, declick.fade());
            ring.read(tmp, k);
            declick.drop(tmp, 0, k);   // 丢掉那段的开头留着和下一块交叉淡化
            ring.skip(drop - k);
            drops++;
            resetWindow();
        }
        int avail = ring.available();
        if (!jitter.canRead(avail, frames, inIo)) {
            underruns++;
            declick.underrun(out, 0, frames);   // 保持最后一个样本并衰减，不在波形中间归零
            resetWindow();
            return;
        }
        int dir = 0;
        if (rate != 0 && drop == 0 && frames >= 4) {
            acc += Math.abs(rate);
            if (acc >= 1) { acc -= 1; dir = rate > 0 ? 1 : -1; }
        }
        if (dir > 0 && avail >= frames + 1) {
            ring.read(tmp, frames + 1);   // 多读 1 个，中间两个合成一个
            int k = frames / 2;
            System.arraycopy(tmp, 0, out, 0, k);
            out[k] = 0.5f * (tmp[k] + tmp[k + 1]);
            System.arraycopy(tmp, k + 2, out, k + 1, frames - k - 1);
            driftDrops++;
        } else if (dir < 0) {
            ring.read(tmp, frames - 1);   // 少读 1 个，中间插一个插值样本
            int k = frames / 2;
            System.arraycopy(tmp, 0, out, 0, k);
            out[k] = 0.5f * (tmp[k - 1] + tmp[k]);
            System.arraycopy(tmp, k, out, k + 1, frames - 1 - k);
            driftDups++;
        } else {
            ring.read(out, frames);
        }
        declick.clean(out, frames);
        track(avail, frames, inIo, outIo);
    }

    private void track(int avail, int frames, int inIo, int outIo) {
        winSum += avail;
        int cycle = Math.max(1, Math.round((float) inIo / frames));
        int window = (WINDOW + cycle - 1) / cycle * cycle;
        if (++winCount < window) return;
        double mean = (double) winSum / winCount;
        winSum = 0;
        winCount = 0;
        if (Double.isNaN(ref)) { ref = mean; return; }   // 开始（或裁剪/欠载）后第一个完整窗口：记下正常水位
        double dev = mean - ref;
        if (Math.abs(dev) <= Math.max(32, frames / 4)) { rate = 0; acc = 0; return; }
        rate = Math.max(-MAX_RATE, Math.min(MAX_RATE, dev / GAIN_BLOCKS));
    }

    private void resetWindow() {
        winSum = 0;
        winCount = 0;
        ref = Double.NaN;
        rate = acc = 0;
    }

    public int underruns() { return underruns; }
    /** 硬裁剪次数。 */
    public int drops() { return drops; }
    public int driftDrops() { return driftDrops; }
    public int driftDups() { return driftDups; }
    public Declick declick() { return declick; }
}
