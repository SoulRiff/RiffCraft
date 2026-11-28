package dev.riffcraft.audio.dsp;

/** Freeverb 算法混响（8 梳状 + 4 全通）。旋钮：DECAY / TONE / MIX。 */
public final class Reverb implements Effect {
    private static final int[] COMBS = {1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617};
    private static final int[] ALLPASSES = {556, 441, 341, 225};
    private final float[][] comb, ap;
    private final int[] combIdx, apIdx;
    private final float[] combStore;
    private final Biquad preHp;
    private float feedback = 0.84f, damp = 0.3f, mix = 0.3f;

    public Reverb(float sr) {
        float s = sr / 44100f;
        comb = new float[COMBS.length][];
        for (int i = 0; i < COMBS.length; i++) comb[i] = new float[(int) (COMBS[i] * s)];
        ap = new float[ALLPASSES.length][];
        for (int i = 0; i < ALLPASSES.length; i++) ap[i] = new float[(int) (ALLPASSES[i] * s)];
        combIdx = new int[COMBS.length];
        apIdx = new int[ALLPASSES.length];
        combStore = new float[COMBS.length];
        preHp = new Biquad(sr, Biquad.HP, 150, 0.707, 0);
    }

    @Override
    public void setParams(float[] p) {
        feedback = 0.70f + p[0] * 0.28f;
        damp = 0.6f - p[1] * 0.55f;
        mix = p[2];
    }

    @Override
    public void process(float[] buf, int n) {
        for (int s = 0; s < n; s++) {
            float x = buf[s];
            float in = preHp.process(x) * 0.015f;
            float out = 0;
            for (int c = 0; c < comb.length; c++) {
                float[] b = comb[c];
                int idx = combIdx[c];
                float y = b[idx];
                combStore[c] = y * (1 - damp) + combStore[c] * damp;
                b[idx] = in + combStore[c] * feedback;
                combIdx[c] = (idx + 1) % b.length;
                out += y;
            }
            for (int a = 0; a < ap.length; a++) {
                float[] b = ap[a];
                int idx = apIdx[a];
                float bo = b[idx];
                b[idx] = out + bo * 0.5f;
                out = bo - out;
                apIdx[a] = (idx + 1) % b.length;
            }
            buf[s] = x * (1 - mix * 0.5f) + out * mix * 3f;
        }
    }
}
