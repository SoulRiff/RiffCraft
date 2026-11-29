package dev.riffcraft.audio.io;

/**
 * 输出回调从环形缓冲取一块（只在输出线程用；零分配、无锁）：硬裁剪（{@link RingTrim}）→ 取数闸门（{@link JitterGate}）
 * → 时钟漂移纠正 → {@link Declick} 去爆音。CoreAudio 输出回调用它；纯逻辑，可单独测试。
 *
 * <p>漂移纠正：输入、输出是两个时钟时积压会慢慢涨或跌。每个窗口（至少 32 块，且盖住输入块的两个周期）统计取数前积压的最小值；
 * 开始播放（或裁剪/欠载）后的第一个窗口的最小值当作正常水位。之后连续两个窗口都比它高出 max(8, frames/4) 以上 →
 * 下一个窗口每块多读 1 个样本，把中间相邻两个合成一个；都比它低这么多 → 每块少读 1 个样本，中间插一个插值样本。
 * 一个样本听不出来，这样多数时候用不着硬裁剪/欠载。积压稳定的干净音频永远不会触发（与以前逐位相同、延迟不变）。
 */
public final class RingRender {
    static final int MIN_WINDOW = 32;

    private final Declick declick;
    private final JitterGate jitter = new JitterGate();
    private final float[] tmp;
    private int winMin = Integer.MAX_VALUE, winCount, mode, streak, lastDir, ref = -1;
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
        int dir = drop > 0 || frames < 4 ? 0 : mode;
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
        if (avail < winMin) winMin = avail;
        int window = Math.max(MIN_WINDOW, 2 * ((inIo + frames - 1) / frames) + 2);
        if (++winCount < window) return;
        if (ref < 0) ref = winMin;   // 开始（或裁剪/欠载）后第一个完整窗口：记下正常水位
        int dev = winMin - ref, margin = Math.max(8, frames / 4);
        int dir = dev > margin ? 1 : dev < -margin ? -1 : 0;
        streak = dir != 0 && dir == lastDir ? streak + 1 : dir != 0 ? 1 : 0;
        lastDir = dir;
        mode = streak >= 2 ? dir : 0;   // 连续两个窗口都偏同一边才纠正（偶尔一个输入回调晚到不算）
        winMin = Integer.MAX_VALUE;
        winCount = 0;
    }

    private void resetWindow() {
        winMin = Integer.MAX_VALUE;
        winCount = 0;
        mode = streak = lastDir = 0;
        ref = -1;
    }

    public int underruns() { return underruns; }
    /** 硬裁剪次数。 */
    public int drops() { return drops; }
    public int driftDrops() { return driftDrops; }
    public int driftDups() { return driftDups; }
    public Declick declick() { return declick; }
}
