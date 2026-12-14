package dev.riffcraft.client.render;

import dev.riffcraft.jam.clock.ClockSync;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 录音台的动画状态（闪灯、磁带轴、电平表）：只由同步的服务器时钟和录音台状态决定（Review Focus 5）。 */
class DeskVisualsTest {
    private static final float[] SILENT = new float[6];
    private static final long T0 = 1_000_000L;   // 阶段 / 歌的开始时刻（服务器毫秒）

    private static DeskVisuals countIn(long at) {
        return DeskVisuals.of(RecPhase.COUNT_IN, T0, false, -1, 120, SILENT, T0 + at);
    }

    @Test
    void countInBlinksOnBeats() {
        // 120 BPM：一拍 500 ms，前一半亮
        assertTrue(countIn(0).recBlinkOn());
        assertTrue(countIn(249).recBlinkOn());
        assertFalse(countIn(250).recBlinkOn());
        assertFalse(countIn(499).recBlinkOn());
        assertTrue(countIn(500).recBlinkOn());
        assertTrue(countIn(1749).recBlinkOn());
        assertFalse(countIn(-1).recBlinkOn(), "phase not started yet (count-in starts after the 400 ms lead)");
        assertFalse(countIn(0).amberOn());
    }

    @Test
    void recordingIsSteadyNotBlink() {
        for (long at = 0; at < 2000; at += 50) {
            DeskVisuals v = DeskVisuals.of(RecPhase.RECORDING, T0, true, T0, 120, SILENT, T0 + at);
            assertFalse(v.recBlinkOn(), "steady REC lamp comes from the block state");
            assertFalse(v.amberOn());
        }
        assertFalse(DeskVisuals.of(RecPhase.IDLE, -1, false, -1, 120, SILENT, T0).recBlinkOn());
    }

    @Test
    void uploadBlinks2Hz() {
        for (long at = 0; at < 2000; at += 25) {
            DeskVisuals v = DeskVisuals.of(RecPhase.UPLOADING, T0, false, -1, 120, SILENT, T0 + at);
            assertEquals(at % 500 < 250, v.amberOn(), "at " + at);
            assertFalse(v.recBlinkOn());
        }
        assertFalse(DeskVisuals.of(RecPhase.RECORDING, T0, false, -1, 120, SILENT, T0 + 10).amberOn());
    }

    @Test
    void reelAngleFromServerClock() {
        assertEquals(90f, DeskVisuals.of(RecPhase.IDLE, -1, true, T0, 120, SILENT, T0 + 500).reelDeg(), 1e-4);
        assertEquals(180f, DeskVisuals.of(RecPhase.IDLE, -1, true, T0, 120, SILENT, T0 + 3000).reelDeg(), 1e-4);
        assertEquals(0f, DeskVisuals.of(RecPhase.IDLE, -1, false, -1, 120, SILENT, T0 + 500).reelDeg(), 0f, "stopped");
        // 在录但歌没在放：从阶段开始算
        assertEquals(90f, DeskVisuals.of(RecPhase.RECORDING, T0, false, -1, 120, SILENT, T0 + 500).reelDeg(), 1e-4);
        // 开始时刻在将来（预备拍里歌还没到 0）：仍按同一公式取模，不跳
        assertEquals(270f, DeskVisuals.of(RecPhase.COUNT_IN, T0 - 2400, true, T0, 120, SILENT, T0 - 500).reelDeg(), 1e-4);
    }

    @Test
    void sameServerTimeSameVisuals() {
        // 两台客户端：本机时钟相差很多、服务器偏移不同，但同步后的服务器时刻相同 → 画面完全一样
        ClockSync a = synced(5_000_000_000L, 1234), b = synced(900_000_000_000L, -777_000);
        long serverNow = T0 + 1337;
        long localA = localFor(a, 5_000_000_000L, serverNow), localB = localFor(b, 900_000_000_000L, serverNow);
        assertNotEquals(localA, localB);
        float[] meters = {0.5f, 0.1f, 0f, 1f, 0.6f, 0.6f};
        for (RecPhase ph : RecPhase.values()) {
            DeskVisuals va = DeskVisuals.of(ph, T0, true, T0 - 3, 97, meters, a.serverNowMs(localA));
            DeskVisuals vb = DeskVisuals.of(ph, T0, true, T0 - 3, 97, meters.clone(), b.serverNowMs(localB));
            assertEquals(va, vb, ph.name());
            assertEquals(va.hashCode(), vb.hashCode());
        }
    }

    /** 零延迟喂 5 个样本：服务器毫秒 = 本机毫秒 + offsetMs。 */
    private static ClockSync synced(long base, long offsetMs) {
        ClockSync s = new ClockSync();
        for (int i = 0; i < 5; i++) {
            long t = base + i * 200_000_000L;
            s.onPong(t, Math.floorDiv(t, 1_000_000L) + offsetMs, t);
        }
        assertTrue(s.synced());
        return s;
    }

    private static long localFor(ClockSync s, long base, long serverMs) {
        long guess = base + (serverMs - s.serverNowMs(base)) * 1_000_000L;
        assertEquals(serverMs, s.serverNowMs(guess));
        return guess;
    }

    @Test
    void meterFill() {
        // 量程 −48…0 dB 线性映射到 0…1
        assertEquals(1f, DeskVisuals.fill(1f), 1e-6);
        assertEquals(1f, DeskVisuals.fill(2f), 0f, "clipped");
        assertEquals((48 - 6.0206f) / 48, DeskVisuals.fill(0.5f), 1e-4);       // −6 dB
        assertEquals(0.5f, DeskVisuals.fill((float) Math.pow(10, -24 / 20.0)), 1e-4);
        assertEquals(0f, DeskVisuals.fill((float) Math.pow(10, -60 / 20.0)), 0f);   // −60 dB：量程以下
        assertEquals(0f, DeskVisuals.fill(0f), 0f);
        assertEquals(0f, DeskVisuals.fill(-1f), 0f);
        assertEquals(0f, DeskVisuals.fill(Float.NaN), 0f);
        assertEquals(1f, DeskVisuals.fill(Float.POSITIVE_INFINITY), 0f, "infinite clips to full scale");
        // 6 条表：第 1–4 轨 + L + R
        DeskVisuals v = DeskVisuals.of(RecPhase.IDLE, -1, true, T0, 120, new float[]{1f, 0.5f, 0f, 0f, 1f, 1f}, T0);
        assertArrayEquals(new float[]{1f, DeskVisuals.fill(0.5f), 0f, 0f, 1f, 1f}, v.meterFill(), 0f);
        assertArrayEquals(new float[6], DeskVisuals.of(RecPhase.IDLE, -1, false, -1, 120, null, T0).meterFill(), 0f);
    }

    @Test
    void ledsFillSmoothly() {
        // 一颗颗亮（33 颗）：比 8 段细；颜色带由模型的 yellow_from / red_from 决定，比例不变
        assertEquals(0, DeskVisuals.leds(0f, 33));
        assertEquals(1, DeskVisuals.leds(0.001f, 33), "anything above the floor lights the first LED");
        assertEquals(17, DeskVisuals.leds(0.5f, 33));
        assertEquals(29, DeskVisuals.leds(DeskVisuals.fill(0.5f), 33), "-6 dB reaches the first red LED");
        assertEquals(33, DeskVisuals.leds(1f, 33));
        assertEquals(33, DeskVisuals.leds(1.5f, 33));
        assertEquals(0, DeskVisuals.leds(-0.2f, 33));
        assertEquals(0, DeskVisuals.leds(Float.NaN, 33));
        // 每加 1 dB 最多多亮一两颗：平滑，不再一跳 4 颗
        int prev = 0;
        for (int db = -48; db <= 0; db++) {
            int n = DeskVisuals.leds(DeskVisuals.fill((float) Math.pow(10, db / 20.0)), 33);
            assertTrue(n - prev <= 2, "step at " + db + " dB");
            assertTrue(n >= prev);
            prev = n;
        }
    }
}
