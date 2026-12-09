package dev.riffcraft.jam.net;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;

/** 全部用注入时钟（纳秒），不 sleep、不读墙钟。每帧 20 ms。 */
class JitterBufferTest {
    static final long MS = 1_000_000L;

    static byte[] frame(int seq) { return new byte[]{(byte) seq, (byte) (seq >> 8), 42}; }

    static int idOf(JitterBuffer.Pull p) { return (p.data()[0] & 0xFF) | ((p.data()[1] & 0xFF) << 8); }

    @Test void inOrderPassesThrough() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        for (int s = 0; s < 4; s++) { jb.push(s, frame(s), t); t += 20 * MS; }
        for (int s = 0; s < 4; s++) {
            JitterBuffer.Pull p = jb.pull(t);
            assertEquals(JitterBuffer.Kind.FRAME, p.kind());
            assertEquals(3, p.length());
            assertEquals(s, idOf(p));
            // 继续喂 1 帧，保持深度
            jb.push(4 + s, frame(4 + s), t);
            t += 20 * MS;
        }
    }

    @Test void startsAfterTargetFill() {
        JitterBuffer jb = new JitterBuffer(80);
        for (int s = 0; s < 3; s++) {
            jb.push(s, frame(s), s * 20 * MS);
            assertEquals(JitterBuffer.Kind.SILENCE, jb.pull(s * 20 * MS).kind(), "未攒够 80ms 不出声");
        }
        assertEquals(60, jb.depthMs());
        jb.push(3, frame(3), 60 * MS);
        assertEquals(80, jb.depthMs());
        JitterBuffer.Pull p = jb.pull(60 * MS);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(0, idOf(p));
        assertEquals(60, jb.depthMs());
    }

    @Test void reordersWithinWindow() {
        JitterBuffer jb = new JitterBuffer(80);
        int[] order = {1, 0, 3, 2, 5, 4, 6, 7};
        long t = 0;
        for (int s : order) { jb.push(s, frame(s), t); t += 10 * MS; }
        for (int s = 0; s < 6; s++) {
            JitterBuffer.Pull p = jb.pull(t);
            assertEquals(JitterBuffer.Kind.FRAME, p.kind(), "frame " + s);
            assertEquals(s, idOf(p));
        }
    }

    @Test void lostFrameReturnsConceal() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        for (int s = 0; s < 8; s++) { if (s != 5) jb.push(s, frame(s), t); t += 20 * MS; }
        for (int s = 0; s < 5; s++) assertEquals(s, idOf(jb.pull(t)));
        assertEquals(JitterBuffer.Kind.CONCEAL, jb.pull(t).kind());
        JitterBuffer.Pull p = jb.pull(t);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(6, idOf(p));
    }

    @Test void duplicateIgnored() {
        JitterBuffer jb = new JitterBuffer(80);
        jb.push(0, frame(0), 0);
        jb.push(0, new byte[]{9, 9, 9}, MS);
        assertEquals(20, jb.depthMs());
        for (int s = 1; s < 4; s++) jb.push(s, frame(s), s * 20 * MS);
        jb.push(2, new byte[]{9, 9, 9}, 70 * MS);
        assertEquals(80, jb.depthMs());
        JitterBuffer.Pull p = jb.pull(80 * MS);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(0, idOf(p));
        assertEquals(42, p.data()[2]);
    }

    @Test void seqWrapAround() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        int start = 65530;
        for (int i = 0; i < 20; i++) {
            jb.push((start + i) & 0xFFFF, frame((start + i) & 0xFFFF), t);
            t += 20 * MS;
            if (i >= 3) {
                JitterBuffer.Pull p = jb.pull(t);
                assertEquals(JitterBuffer.Kind.FRAME, p.kind(), "i=" + i);
                assertEquals((start + i - 3) & 0xFFFF, idOf(p));
            }
        }
    }

    @Test void stopsToSilenceAfterStreamEnds() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        for (int s = 0; s < 4; s++) { jb.push(s, frame(s), t); t += 20 * MS; }
        for (int s = 0; s < 4; s++) assertEquals(JitterBuffer.Kind.FRAME, jb.pull(t).kind());
        assertEquals(JitterBuffer.Kind.CONCEAL, jb.pull(t).kind(), "刚欠载：隐藏");
        t += 2000 * MS;
        assertEquals(JitterBuffer.Kind.SILENCE, jb.pull(t).kind());
    }

    @Test void recoversAfterBurst() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        int seq = 0;
        int lastOut = -1;
        // 稳态 1 s：每 40ms 一个 2 帧包，每 20ms 拉一次
        for (int tick = 0; tick < 50; tick++) {
            if (tick % 2 == 0) { jb.push(seq, frame(seq), t); jb.push(seq + 1, frame(seq + 1), t); seq += 2; }
            JitterBuffer.Pull p = jb.pull(t);
            if (p.kind() == JitterBuffer.Kind.FRAME) { assertTrue(idOf(p) > lastOut, "monotonic"); lastOut = idOf(p); }
            t += 20 * MS;
        }
        // 网络卡 500 ms（缓冲仍在运行：只 CONCEAL，不判停止），然后一次性到齐积压
        int conceals = 0;
        for (int tick = 0; tick < 25; tick++) {
            if (jb.pull(t).kind() == JitterBuffer.Kind.CONCEAL) conceals++;
            t += 20 * MS;
        }
        assertTrue(conceals >= 20, "stall should conceal, not go silent: " + conceals);
        for (int i = 0; i < 25; i++) { jb.push(seq, frame(seq), t); seq++; }
        assertTrue(jb.depthMs() >= 400, "burst depth " + jb.depthMs());
        int dropsBefore = jb.droppedFrames;
        int firstInBand = -1;
        for (int tick = 0; tick < 150; tick++) {
            if (tick % 2 == 0) { jb.push(seq, frame(seq), t); jb.push(seq + 1, frame(seq + 1), t); seq += 2; }
            assertTrue(jb.depthMs() <= 64 * 20, "depth exceeds ring: " + jb.depthMs());
            JitterBuffer.Pull p = jb.pull(t);
            if (p.kind() == JitterBuffer.Kind.FRAME) {
                assertTrue(idOf(p) > lastOut, "output must be strictly increasing: " + idOf(p) + " after " + lastOut);
                lastOut = idOf(p);
            }
            int d = jb.depthMs();
            boolean in = Math.abs(d - 80) <= 20;
            if (firstInBand < 0 && in) firstInBand = tick;
            if (firstInBand >= 0) assertTrue(in, "left band at tick " + tick + " depth " + d);
            t += 20 * MS;
        }
        assertTrue(firstInBand >= 0 && firstInBand < 100, "band reached at tick " + firstInBand);
        assertTrue(150 - firstInBand >= 50, "held >= 1 s after reaching band");
        assertTrue(jb.droppedFrames > dropsBefore, "catch-up should drop frames");
    }

    @Test void streamStoppedLongerThanOneSecondGoesSilentAndRestartsCleanly() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        int seq = 0;
        for (int s = 0; s < 6; s++) { jb.push(seq, frame(seq), t); seq++; t += 20 * MS; }
        for (int i = 0; i < 6; i++) jb.pull(t);
        // 停 1.2 s：先 CONCEAL，最终 SILENCE
        int conceals = 0;
        JitterBuffer.Kind last = null;
        for (int tick = 0; tick < 60; tick++) {
            t += 20 * MS;
            last = jb.pull(t).kind();
            if (last == JitterBuffer.Kind.CONCEAL) conceals++;
        }
        assertEquals(JitterBuffer.Kind.SILENCE, last);
        assertTrue(conceals <= 55, "conceals " + conceals);
        assertEquals(0, jb.depthMs());
        // 重新开始（序号接着走），干净地重新缓冲后出帧
        int first = seq;
        for (int s = 0; s < 4; s++) {
            jb.push(seq, frame(seq), t); seq++; t += 20 * MS;
        }
        JitterBuffer.Pull p = jb.pull(t);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(first, idOf(p));
    }

    @Test void multiMinutePauseThenResume() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        int seq = 0;
        for (int tick = 0; tick < 50; tick++) {
            if (tick % 2 == 0) { jb.push(seq, frame(seq), t); jb.push(seq + 1, frame(seq + 1), t); seq += 2; }
            jb.pull(t);
            t += 20 * MS;
        }
        int conceals = 0, silences = 0;
        for (int tick = 0; tick < 6000; tick++) { // 2 分钟
            t += 20 * MS;
            JitterBuffer.Kind k = jb.pull(t).kind();
            if (k == JitterBuffer.Kind.CONCEAL) conceals++; else if (k == JitterBuffer.Kind.SILENCE) silences++;
        }
        assertTrue(conceals <= 55, "conceals " + conceals);
        assertTrue(silences >= 5900, "silences " + silences);
        seq += 5000; // 对端也走了很久
        int first = seq & 0xFFFF;
        for (int i = 0; i < 4; i++) { jb.push((seq + i) & 0xFFFF, frame((seq + i) & 0xFFFF), t); }
        assertEquals(80, jb.depthMs());
        JitterBuffer.Pull p = jb.pull(t);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(first, idOf(p));
    }

    @Test void wrapAcrossDuplicateLateReorderAndDrop() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        // 乱序跨回绕：65534 丢失，65535 与 0 颠倒，65535 重复
        int[] order = {65532, 65533, 0, 65535, 65535, 1, 2};
        for (int s : order) { jb.push(s, frame(s), t); t += 5 * MS; }
        assertEquals(7 * 20, jb.depthMs());
        int[] expect = {65532, 65533, -1, 65535, 0, 1, 2};
        for (int e : expect) {
            JitterBuffer.Pull p = jb.pull(t);
            if (e < 0) { assertEquals(JitterBuffer.Kind.CONCEAL, p.kind()); assertNull(p.data()); }
            else { assertEquals(JitterBuffer.Kind.FRAME, p.kind()); assertEquals(e, idOf(p)); }
        }
        // 迟到的 65534 已被越过：丢弃
        int late = jb.lateFrames;
        jb.push(65534, frame(65534), t);
        assertEquals(late + 1, jb.lateFrames);
        assertEquals(0, jb.depthMs());
        // 已播过的 0 再来一次：也是迟到
        jb.push(0, frame(0), t);
        assertEquals(late + 2, jb.lateFrames);
    }

    @Test void lateFrameAfterConcealAdvanceIsDropped() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        for (int s = 0; s < 8; s++) { if (s != 5) jb.push(s, frame(s), t); t += 20 * MS; }
        for (int s = 0; s < 5; s++) assertEquals(s, idOf(jb.pull(t)));
        assertEquals(JitterBuffer.Kind.CONCEAL, jb.pull(t).kind());
        jb.push(5, frame(5), t); // 迟到
        assertEquals(1, jb.lateFrames);
        JitterBuffer.Pull p = jb.pull(t);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(6, idOf(p));
    }

    @Test void farAheadSeqResyncs() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        for (int s = 0; s < 6; s++) { jb.push(s, frame(s), t); t += 20 * MS; }
        assertEquals(JitterBuffer.Kind.FRAME, jb.pull(t).kind());
        jb.push(1 + 64, frame(1 + 64), t); // 领先 nextSeq(1) 恰好 64 帧
        assertEquals(20, jb.depthMs(), "resync keeps only the new stream");
        assertEquals(JitterBuffer.Kind.SILENCE, jb.pull(t).kind(), "re-buffering after resync");
        for (int s = 66; s < 69; s++) { t += 20 * MS; jb.push(s, frame(s), t); }
        JitterBuffer.Pull p = jb.pull(t);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(65, idOf(p));
    }

    @Test void farBehindRestartRecoversAfterStopTimeout() {
        JitterBuffer jb = new JitterBuffer(80);
        long t = 0;
        int seq = 30000;
        for (int s = 0; s < 6; s++) { jb.push(seq + s, frame(seq + s), t); t += 20 * MS; }
        for (int i = 0; i < 4; i++) jb.pull(t);
        // 对端序号重置为很小的数（远落后）：已开播时被当作迟到帧丢弃，直到判定停止后重新定基
        int conceals = 0;
        JitterBuffer.Kind last = null;
        int n = 0;
        while (n < 80 && last != JitterBuffer.Kind.SILENCE) {
            t += 20 * MS;
            jb.push(5 + n, frame(5 + n), t);
            last = jb.pull(t).kind();
            if (last == JitterBuffer.Kind.CONCEAL) conceals++;
            n++;
        }
        assertEquals(JitterBuffer.Kind.SILENCE, last);
        assertTrue(conceals <= 55, "conceals " + conceals);
        assertTrue(jb.lateFrames > 0);
        // 重新定基后，新流从其首帧开始播
        int base = 1000;
        for (int s = 0; s < 4; s++) { t += 20 * MS; jb.push(base + s, frame(base + s), t); }
        JitterBuffer.Pull p = jb.pull(t);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(base, idOf(p));
    }

    @Test void noAllocationInSteadyState() {
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long tid = Thread.currentThread().getId();
        JitterBuffer jb = new JitterBuffer(80);
        byte[] f = new byte[100];
        long[] tt = {0};
        int[] seq = {0};
        Runnable cycle = () -> {
            jb.push(seq[0], f, tt[0]); jb.push(seq[0] + 1, f, tt[0]);
            seq[0] = (seq[0] + 2) & 0xFFFF;
            jb.pull(tt[0]); tt[0] += 20 * MS;
            jb.pull(tt[0]); tt[0] += 20 * MS;
        };
        for (int i = 0; i < 20_000; i++) cycle.run(); // 预热（JIT）
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 10_000; i++) cycle.run();
        long used = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(used <= 1024, "allocated " + used + " bytes");
    }

    @Test void resetDropsEverythingAndRebasesOnNextPush() {
        JitterBuffer jb = new JitterBuffer(40);
        long t = 0;
        for (int s = 0; s < 10; s++) { jb.push(s, frame(s), t); t += 20 * MS; }
        assertTrue(jb.depthMs() > 0);
        jb.reset();
        assertEquals(0, jb.depthMs());
        assertEquals(JitterBuffer.Kind.SILENCE, jb.pull(t).kind(), "nothing old is played after reset");
        // 下一包重新定基：从 500 开始，攒够目标深度后按顺序出
        jb.push(500, frame(500), t);
        jb.push(501, frame(501), t);
        JitterBuffer.Pull p = jb.pull(t);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(500, idOf(p));
    }

    /** 同一帧收到两次（比如回环测试里服务器发了两遍）：只播一次，记在 duplicateFrames 里，不算 late。 */
    @Test void duplicateFramesAreCountedAndPlayedOnce() {
        JitterBuffer jb = new JitterBuffer(20);
        jb.push(0, frame(0), 0);
        jb.push(0, frame(0), 0);
        jb.push(1, frame(1), 20 * MS);
        jb.push(1, frame(1), 20 * MS);
        assertEquals(2, jb.duplicateFrames);
        assertEquals(0, jb.lateFrames);
        JitterBuffer.Pull p = jb.pull(20 * MS);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(0, idOf(p));
        p = jb.pull(40 * MS);
        assertEquals(JitterBuffer.Kind.FRAME, p.kind());
        assertEquals(1, idOf(p));
        assertEquals(JitterBuffer.Kind.CONCEAL, jb.pull(60 * MS).kind(), "the duplicate is not played again");
    }
}
