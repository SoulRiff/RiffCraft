package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import static dev.riffcraft.audio.io.DeclickTest.MAX_JUMP;
import static org.junit.jupiter.api.Assertions.*;

/** CoreAudio 输出回调的取数路径（环形缓冲 → 裁剪/闸门/漂移纠正/去爆音）。 */
class RingRenderTest {
    static final int B = 128;
    final FloatRing ring = new FloatRing(8192);
    final RingRender rr = new RingRender(48000, 4096);
    final DeclickTest.Sine src = new DeclickTest.Sine();
    final DeclickTest.Tape tape = new DeclickTest.Tape();
    final float[] in = new float[4096], out = new float[4096];

    void input(int n) { src.fill(in, 0, n); ring.write(in, n); }
    void render(int frames) { rr.render(ring, out, frames, B, B); tape.add(out, frames); }

    /** 先攒够并播一会儿，返回启动时的欠载数（闸门在攒余量时也计欠载）。 */
    int warmUp() {
        for (int k = 0; k < 20; k++) { input(B); render(B); }
        return rr.underruns();
    }

    @Test void cleanStreamIsBitExactAndNotDelayed() {
        // 稳定的输入：输出就是输入原样（只差启动攒余量），不插值、不丢、不补
        DeclickTest.Sine ref = new DeclickTest.Sine();
        float[] expect = new float[B];
        input(B); render(B);   // 攒余量：静音
        for (int k = 0; k < 2000; k++) {
            input(B); render(B);
            ref.fill(expect, 0, B);
            if (k < 2) continue;   // 启动时从静音淡入（192 个样本）
            for (int i = 0; i < B; i++) assertEquals(expect[i], out[i], 0f, "block " + k + " sample " + i);
        }
        assertEquals(0, rr.drops());
        assertEquals(0, rr.driftDrops() + rr.driftDups());
        assertEquals(B, ring.available());   // 延迟和原来一样：只留一个输入块
    }

    @Test void stallUnderrunHasNoJumpAndResumes() {
        int u0 = warmUp();
        for (int k = 0; k < 3; k++) render(B);          // 输入卡住（GC 停顿）
        for (int k = 0; k < 6; k++) { input(B); input(B); render(B); }   // 之后一下补进来
        for (int k = 0; k < 50; k++) { input(B); render(B); }
        assertTrue(rr.underruns() > u0);
        assertTrue(tape.maxJump < MAX_JUMP, "jump " + tape.maxJump);
    }

    @Test void burstTrimHasNoJump() {
        warmUp();
        for (int k = 0; k < 6; k++) input(B);           // 输出卡住后输入积压了一大截
        render(B);
        for (int k = 0; k < 50; k++) { input(B); render(B); }
        assertEquals(1, rr.drops());
        assertTrue(tape.maxJump < MAX_JUMP, "jump " + tape.maxJump);
    }

    /** 输入每 every 块多给（sign=+1）或少给（-1）1 个样本；返回后一半里每块是否纠正过的最长连续段，并检查纠正速率。 */
    void clockOffset(int every, int sign, int blocks) {
        warmUp();
        int half = blocks / 2, corrected = 0, run = 0, maxRun = 0;
        for (int k = 0; k < blocks; k++) {
            int before = rr.driftDrops() + rr.driftDups();
            input(k % every == 0 ? B + sign : B);
            render(B);
            boolean c = rr.driftDrops() + rr.driftDups() != before;
            run = c ? run + 1 : 0;
            maxRun = Math.max(maxRun, run);
            if (k >= half && c) corrected++;
        }
        int expected = half / every;   // 稳态时纠正速率应当等于实际漂移
        assertTrue(corrected > expected * 0.85 && corrected < expected * 1.15, "corrected " + corrected + " expected " + expected);
        assertTrue(maxRun <= 1, "corrections must never run once per block: " + maxRun);
        assertEquals(0, rr.drops());
        assertTrue(tape.maxJump < MAX_JUMP, "jump " + tape.maxJump);
    }

    @Test void fastInputClockIsCorrectedAtTheDriftRate() {
        clockOffset(8, +1, 40_000);   // 输入快约 0.1%
        assertEquals(0, rr.driftDups());
        assertTrue(ring.available() <= 2 * B);
    }

    @Test void slowInputClockIsCorrectedAtTheDriftRate() {
        int u0 = warmUp();
        clockOffset(8, -1, 40_000);   // 输入慢约 0.1%
        assertEquals(u0, rr.underruns());
        assertEquals(0, rr.driftDrops());
    }

    @Test void fasterDriftIsStillCorrectedWithoutTrims() {
        clockOffset(4, +1, 40_000);   // 约 0.2%
    }

    @Test void sameClockWithCallbackJitterIsNeverCorrected() {
        for (double p : new double[]{0.005, 0.05, 0.3}) {
            RingRender r = new RingRender(48000, 4096);
            FloatRing q = new FloatRing(8192);
            java.util.Random rnd = new java.util.Random(42);
            int owed = 0;
            for (int k = 0; k < 40_000; k++) {
                owed += B;
                if (owed >= 2 * B || rnd.nextDouble() >= p) {   // 输入回调有时晚到一块，之后一次补两块
                    src.fill(in, 0, owed);
                    q.write(in, owed);
                    owed = 0;
                }
                r.render(q, out, B, B, B);
            }
            assertEquals(0, r.driftDrops() + r.driftDups(), "jitter p=" + p);
            assertEquals(0, r.drops(), "jitter p=" + p);
        }
    }

    @Test void largeInputBlocksDoNotTriggerDriftCorrection() {
        // 输入 I/O 512、输出 128：积压按 640/512/384/256 循环是正常的
        for (int k = 0; k < 4000; k++) {
            if (k % 4 == 0) input(512);
            rr.render(ring, out, B, 512, B);
        }
        assertEquals(0, rr.drops());
        assertEquals(0, rr.driftDrops() + rr.driftDups());
    }

    @Test void largeOutputBlocksDoNotTriggerDriftCorrection() {
        // 输入 128、输出 512
        for (int k = 0; k < 4000; k++) {
            for (int j = 0; j < 4; j++) input(B);
            rr.render(ring, out, 512, B, 512);
        }
        assertEquals(0, rr.drops());
        assertEquals(0, rr.driftDrops() + rr.driftDups());
    }

    @Test void renderAllocatesNothing() {
        var mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        Assumptions.assumeTrue(mx.isThreadAllocatedMemoryEnabled());
        long tid = Thread.currentThread().getId();
        int[] k = {0};
        Runnable cycle = () -> {
            int i = k[0]++;
            int n = i % 97 == 0 ? 6 * B : i % 89 == 0 ? 0 : i % 4 == 0 ? B + 1 : B;   // 扫过裁剪、欠载、漂移各分支
            for (int j = 0; j < n; j += B) ring.write(in, Math.min(B, n - j));
            rr.render(ring, out, B, B, B);
        };
        for (int i = 0; i < 20_000; i++) cycle.run();
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 50_000; i++) cycle.run();
        assertTrue(mx.getThreadAllocatedBytes(tid) - before <= 1024);
    }
}
