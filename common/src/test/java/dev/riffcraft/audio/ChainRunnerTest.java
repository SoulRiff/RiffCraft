package dev.riffcraft.audio;

import dev.riffcraft.api.ChainStage;
import dev.riffcraft.audio.dsp.AcousticBody;
import dev.riffcraft.audio.dsp.Effect;
import dev.riffcraft.audio.dsp.PickupVoice;
import dev.riffcraft.audio.dsp.PickupVoicer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ChainRunnerTest {
    static final float[] RATES = {44100f, 48000f, 96000f};
    static final int B = 256;

    static float[] noise(float sr, double seconds, long seed) {
        Random r = new Random(seed);
        float[] x = new float[(int) (sr * seconds)];
        for (int i = 0; i < x.length; i++) x[i] = (float) (r.nextGaussian() * 0.1);
        return x;
    }

    /** 分块跑整个数组；每块调用 step（音频线程上的一次 process）。 */
    interface Step { void run(float[] blk, int n); }

    static void blocks(float[] x, Step s) {
        float[] blk = new float[B];
        for (int off = 0; off < x.length; off += B) {
            int n = Math.min(B, x.length - off);
            System.arraycopy(x, off, blk, 0, n);
            s.run(blk, n);
            System.arraycopy(blk, 0, x, off, n);
        }
    }

    /** 记录 PRE_PEDALS 插入点看到的信号（验证琴箱在它之前）。 */
    static final class Capture implements ChainStage {
        float[] seen;
        int pos;
        @Override public Position position() { return Position.PRE_PEDALS; }
        @Override public Effect createEffect(float sampleRate) {
            return new Effect() {
                @Override public void setParams(float[] params) {}
                @Override public void process(float[] buf, int n) {
                    System.arraycopy(buf, 0, seen, pos, n);
                    pos += n;
                }
            };
        }
    }

    static ChainConfig cfg(AcousticBody.Type body) {
        return ChainConfig.DRY.withPickups(PickupVoice.HUMBUCKER, PickupVoice.PIEZO).withBody(body);
    }

    @Test void withBodyKeepsEverythingElse() {
        ChainConfig a = ChainConfig.DRY.withPickups(PickupVoice.HUMBUCKER, PickupVoice.PIEZO);
        assertNull(a.bodyType());
        assertNull(ChainConfig.DRY.bodyType());
        ChainConfig b = a.withBody(AcousticBody.Type.JUMBO);
        assertEquals(AcousticBody.Type.JUMBO, b.bodyType());
        assertSame(a.pickupReal(), b.pickupReal());
        assertSame(a.pickupTarget(), b.pickupTarget());
        assertSame(a.pedalTypes(), b.pedalTypes());
        assertEquals(a.gainLeft(), b.gainLeft());
        // withPickups 不能把琴箱丢掉
        assertEquals(AcousticBody.Type.JUMBO, b.withPickups(PickupVoice.SINGLE, PickupVoice.PIEZO).bodyType());
    }

    /** bodyType 为 null：输出与"只有拾音器换声"（接入琴箱之前的链路）逐位相同。 */
    @Test void nullBodyIsBitIdenticalToPickupOnlyChain() {
        for (float sr : RATES) {
            float[] src = noise(sr, 1, 1);
            float[] ref = src.clone();
            PickupVoicer pv = new PickupVoicer(sr);
            blocks(ref, (b, n) -> { pv.set(PickupVoice.HUMBUCKER, PickupVoice.PIEZO); pv.process(b, n); });

            ChainRunner r = new ChainRunner(sr, List.of());
            ChainConfig c = cfg(null);
            float[] x = src.clone();
            blocks(x, (b, n) -> r.process(c, b, n));
            assertArrayEquals(ref, x, "sr " + sr);
        }
    }

    /** 有箱型：经过琴箱，且位置在拾音器换声之后、PRE_PEDALS 之前（与手工串接逐位相同）。 */
    @Test void bodyRunsAfterPickupBeforePrePedals() {
        for (float sr : RATES) {
            for (AcousticBody.Type t : AcousticBody.Type.values()) {
                float[] src = noise(sr, 1, 2);
                float[] ref = src.clone();
                PickupVoicer pv = new PickupVoicer(sr);
                AcousticBody ab = new AcousticBody(sr);
                blocks(ref, (b, n) -> {
                    pv.set(PickupVoice.HUMBUCKER, PickupVoice.PIEZO);
                    pv.process(b, n);
                    ab.setType(t);
                    ab.process(b, n);
                });

                float[] pickupOnly = src.clone();
                PickupVoicer pv2 = new PickupVoicer(sr);
                blocks(pickupOnly, (b, n) -> { pv2.set(PickupVoice.HUMBUCKER, PickupVoice.PIEZO); pv2.process(b, n); });

                Capture cap = new Capture();
                cap.seen = new float[src.length];
                ChainRunner r = new ChainRunner(sr, List.of(cap));
                ChainConfig c = cfg(t);
                float[] x = src.clone();
                blocks(x, (b, n) -> r.process(c, b, n));

                assertArrayEquals(ref, x, t + " sr " + sr);
                assertArrayEquals(ref, cap.seen, "PRE_PEDALS sees bodied signal, " + t + " sr " + sr);
                double diff = 0, e = 0;
                for (int i = 0; i < x.length; i++) {
                    diff += (x[i] - pickupOnly[i]) * (double) (x[i] - pickupOnly[i]);
                    e += pickupOnly[i] * (double) pickupOnly[i];
                }
                assertTrue(diff > e * 0.01, "body audibly changes output " + t + " sr " + sr + " " + diff / e);
            }
        }
    }

    /** 每块跟着配置走：有型 → 切回 null，淡出结束后逐位直通（DRY 无拾音器换声，便于逐位比较）。 */
    @Test void followsConfigEveryBlockAndReturnsToBitExact() {
        float sr = 48000f;
        ChainRunner r = new ChainRunner(sr, List.of());
        ChainConfig withBody = ChainConfig.DRY.withBody(AcousticBody.Type.D_TYPE);
        float[] a = noise(sr, 0.3, 5), aref = a.clone();
        blocks(a, (b, n) -> r.process(withBody, b, n));
        assertFalse(java.util.Arrays.equals(aref, a), "body engaged");
        blocks(noise(sr, 0.1, 6), (b, n) -> r.process(ChainConfig.DRY, b, n));
        float[] y = noise(sr, 0.5, 7), yref = y.clone();
        blocks(y, (b, n) -> r.process(ChainConfig.DRY, b, n));
        assertArrayEquals(yref, y, "back to null body is bit-exact");
    }
}
