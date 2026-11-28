package dev.riffcraft.audio.dsp;

/** 把真实拾音器的特征换成目标型号的：去掉真实谐振峰 → 加上目标谐振峰 → 补低频差 → 补输出差。相同或"关闭"时直通。 */
public final class PickupVoicer {
    private final Biquad undo, apply, low;
    private PickupVoice real, target;
    private boolean active;
    private float level = 1f;

    public PickupVoicer(float sr) {
        undo = new Biquad(sr, Biquad.PEAK, 1000, 1, 0);
        apply = new Biquad(sr, Biquad.PEAK, 1000, 1, 0);
        low = new Biquad(sr, Biquad.LOWSHELF, 200, 0.707, 0);
    }

    /** real 为 null 表示玩家没设置（不处理）；target 为 null 表示手上的琴没有类型。只在变化时重算。 */
    public void set(PickupVoice real, PickupVoice target) {
        if (real == this.real && target == this.target) return;
        this.real = real;
        this.target = target;
        active = real != null && target != null && real != target;
        if (!active) return;
        undo.set(Biquad.PEAK, real.hz, real.q, -real.peakDb);
        apply.set(Biquad.PEAK, target.hz, target.q, target.peakDb);
        low.set(Biquad.LOWSHELF, 200, 0.707, target.lowDb - real.lowDb);
        level = (float) Math.pow(10, (target.levelDb - real.levelDb) / 20);
    }

    public void process(float[] buf, int n) {
        if (!active) return;
        for (int i = 0; i < n; i++) buf[i] = low.process(apply.process(undo.process(buf[i]))) * level;
    }
}
