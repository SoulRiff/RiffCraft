package dev.riffcraft.audio.dsp;

/** 调音表：打开时静音输出，每攒够 4096 个样本检测一次音高，结果写进 TunerReadout。无旋钮。 */
public final class Tuner implements Effect {
    private final float sr;
    private final float[] acc = new float[4096];
    private final PitchDetector det;
    private int fill;

    public Tuner(float sr) {
        this.sr = sr;
        det = new PitchDetector((int) (sr / 70f));
    }

    @Override
    public void setParams(float[] params) {}

    @Override
    public void process(float[] buf, int n) {
        for (int i = 0; i < n; i++) {
            acc[fill++] = buf[i];
            buf[i] = 0f;
            if (fill == acc.length) {
                TunerReadout.set(det.run(acc, acc.length, sr));
                fill = 0;
            }
        }
    }

    @Override
    public void reset() { fill = 0; }
}
