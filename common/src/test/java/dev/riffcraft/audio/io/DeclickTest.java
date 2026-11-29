package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeclickTest {
    static final double SR = 48000;
    /** 0.5 幅度 440 Hz 正弦相邻样本最大差约 0.029；超过 0.05 就是跳变（爆音）。 */
    static final float MAX_JUMP = 0.05f;
    static final int B = 128;

    /** 连续的正弦源。 */
    static final class Sine {
        long n;
        void fill(float[] b, int off, int len) {
            for (int i = 0; i < len; i++) b[off + i] = (float) (0.5 * Math.sin(2 * Math.PI * 440 * (n++) / SR));
        }
    }

    /** 拼起来的输出流：记录最大相邻跳变。 */
    static final class Tape {
        float last; float maxJump; boolean first = true;
        void add(float[] b, int n) {
            for (int i = 0; i < n; i++) {
                if (!first) maxJump = Math.max(maxJump, Math.abs(b[i] - last));
                first = false;
                last = b[i];
            }
        }
    }

    @Test void fadeScalesWithSampleRate() {
        assertEquals(192, Declick.fadeFor(48000));
        assertEquals(384, Declick.fadeFor(96000));
        assertEquals(176, Declick.fadeFor(44100));
        assertEquals(192, new Declick(48000).fade());
    }

    @Test void cleanAudioIsUntouched() {
        Declick d = new Declick(SR);
        Sine s = new Sine();
        float[] b = new float[B], ref = new float[B];
        Sine r = new Sine();
        for (int k = 0; k < 50; k++) {
            s.fill(b, 0, B);
            r.fill(ref, 0, B);
            d.clean(b, B);
            assertArrayEquals(ref, b);
        }
    }

    @Test void underrunHoldsAndDecaysWithoutJump() {
        Declick d = new Declick(SR);
        Sine s = new Sine();
        Tape t = new Tape();
        float[] b = new float[B];
        for (int k = 0; k < 7; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        float before = d.last();
        assertTrue(Math.abs(before) > 0.1f, "test needs to cut mid-waveform: " + before);
        for (int k = 0; k < 3; k++) { d.underrun(b, 0, B); t.add(b, B); }
        assertTrue(t.maxJump < MAX_JUMP, "jump " + t.maxJump);
        assertEquals(0f, b[B - 1], 0f);   // 3 × 128 > 192：已经衰减到 0
        assertEquals(0f, d.last(), 0f);
    }

    @Test void partialUnderrunKeepsRealSamplesThenDecays() {
        Declick d = new Declick(SR);
        Sine s = new Sine();
        Tape t = new Tape();
        float[] b = new float[B];
        for (int k = 0; k < 5; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        s.fill(b, 0, 40);
        float real = b[39];
        d.underrun(b, 40, B);
        assertEquals(real, b[39], 0f);
        t.add(b, B);
        assertTrue(t.maxJump < MAX_JUMP, "jump " + t.maxJump);
    }

    @Test void resumeAfterUnderrunFadesIn() {
        Declick d = new Declick(SR);
        Sine s = new Sine();
        Tape t = new Tape();
        float[] b = new float[B];
        for (int k = 0; k < 7; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        d.underrun(b, 0, B); t.add(b, B);    // 尾巴还没衰减完就恢复
        s.n += 3000;                          // 恢复的数据和之前不连续
        float peak = 0;
        for (int k = 0; k < 6; k++) {
            s.fill(b, 0, B); d.clean(b, B); t.add(b, B);
            if (k == 0) for (int i = 0; i < 32; i++) peak = Math.max(peak, Math.abs(b[i]));
        }
        assertTrue(t.maxJump < MAX_JUMP, "jump " + t.maxJump);
        assertTrue(peak < 0.25f, "first resumed samples should be faded: " + peak);
        assertFalse(d.transitioning());
    }

    @Test void dropCrossfadesIntoNextBlock() {
        Declick d = new Declick(SR);
        Sine s = new Sine();
        Tape t = new Tape();
        float[] b = new float[B], skipped = new float[700];
        for (int k = 0; k < 7; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        s.fill(skipped, 0, 400);              // 丢掉 400 个样本（相位跳一大截）
        d.drop(skipped, 0, 400);
        for (int k = 0; k < 4; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        assertTrue(t.maxJump < MAX_JUMP, "jump " + t.maxJump);
        assertFalse(d.transitioning());
    }

    @Test void twoDropsBeforeAnyPlaybackStaySmooth() {
        Declick d = new Declick(SR);
        Sine s = new Sine();
        Tape t = new Tape();
        float[] b = new float[B], skipped = new float[B];
        for (int k = 0; k < 7; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        s.fill(skipped, 0, B); d.drop(skipped, 0, B);   // OpenAL/Java Sound：整块被丢，连丢两块
        s.fill(skipped, 0, B); d.drop(skipped, 0, B);
        for (int k = 0; k < 4; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        assertTrue(t.maxJump < MAX_JUMP, "jump " + t.maxJump);
    }

    @Test void dropDuringCrossfadeRebuildsTheContinuation() {
        // 丢 → 播一块（交叉淡化还没走完）→ 再丢 → 播：第二次丢弃也不能跳变
        Declick d = new Declick(SR);
        Sine s = new Sine();
        Tape t = new Tape();
        float[] b = new float[B], skipped = new float[400];
        for (int k = 0; k < 7; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        s.fill(skipped, 0, 400); d.drop(skipped, 0, 400);
        s.fill(b, 0, B); d.clean(b, B); t.add(b, B);
        assertTrue(d.transitioning());   // 192 的淡化只走了 128
        s.fill(skipped, 0, 300); d.drop(skipped, 0, 300);
        for (int k = 0; k < 4; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        assertTrue(t.maxJump < MAX_JUMP, "jump " + t.maxJump);
        assertFalse(d.transitioning());
    }

    @Test void gapFadesInFromSilence() {
        Declick d = new Declick(SR);
        Sine s = new Sine();
        Tape t = new Tape();
        float[] b = new float[B];
        for (int k = 0; k < 7; k++) { s.fill(b, 0, B); d.clean(b, B); }
        d.gap();                              // 设备已经播完、变成静音
        t.add(new float[1], 1);
        for (int k = 0; k < 4; k++) { s.fill(b, 0, B); d.clean(b, B); t.add(b, B); }
        assertTrue(t.maxJump < MAX_JUMP, "jump " + t.maxJump);
    }

    @Test void callbackPathAllocatesNothing() {
        var mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        Assumptions.assumeTrue(mx.isThreadAllocatedMemoryEnabled());
        Declick d = new Declick(SR);
        float[] b = new float[B];
        long tid = Thread.currentThread().getId();
        Runnable cycle = () -> {
            for (int i = 0; i < B; i++) b[i] = 0.3f;
            d.clean(b, B);
            d.underrun(b, 17, B);
            d.clean(b, B);
            d.drop(b, 0, B);
            d.clean(b, B);
            d.gap();
            d.clean(b, B);
        };
        for (int i = 0; i < 20_000; i++) cycle.run();
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 50_000; i++) cycle.run();
        assertTrue(mx.getThreadAllocatedBytes(tid) - before <= 1024);
    }
}
