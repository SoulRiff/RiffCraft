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
        // 稳态 1 s：每 40ms 一个 2 帧包，每 20ms 拉一次
        for (int tick = 0; tick < 50; tick++) {
            if (tick % 2 == 0) { jb.push(seq, frame(seq), t); jb.push(seq + 1, frame(seq + 1), t); seq += 2; }
            jb.pull(t);
            t += 20 * MS;
        }
        // 网络卡 500 ms（消费者照常拉），然后一次性到齐 500ms 的积压
        for (int tick = 0; tick < 25; tick++) { jb.pull(t); t += 20 * MS; }
        for (int i = 0; i < 25; i++) { jb.push(seq, frame(seq), t); seq++; }
        assertTrue(jb.depthMs() >= 400, "burst depth " + jb.depthMs());
        // 之后恢复正常节奏；2 秒内深度回到 target±20
        for (int tick = 0; tick < 100; tick++) {
            if (tick % 2 == 0) { jb.push(seq, frame(seq), t); jb.push(seq + 1, frame(seq + 1), t); seq += 2; }
            jb.pull(t);
            t += 20 * MS;
        }
        int d = jb.depthMs();
        assertTrue(Math.abs(d - 80) <= 20, "depth after recovery = " + d);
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
}
