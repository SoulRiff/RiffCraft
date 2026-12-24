package dev.riffcraft.jam.song;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TimelineTest {
    private static TimelineFrame f(int pos, boolean playing, int level, float strum,
                                   float yaw, float pitch, float body, double x, double y, double z) {
        return new TimelineFrame(pos, playing, (byte) level, strum, yaw, pitch, body, new Vec3(x, y, z));
    }

    @Test
    void baseYawIsTheFirstFrameYawAndSurvivesEncoding() throws IOException {
        assertEquals(0f, Timeline.baseYaw(List.of()));
        List<TimelineFrame> in = List.of(f(0, true, 1, 0f, 33.37f, 0, 0, 0, 0, 0), f(2400, true, 1, 0f, -120f, 0, 0, 1, 0, 0));
        assertEquals(33.37f, Timeline.baseYaw(in));
        assertEquals(33.37f, Timeline.baseYaw(Timeline.decode(Timeline.encode(in))), 0.01f, "quantization stays well under 1 degree");
    }

    @Test
    void roundTripWithinQuantization() throws IOException {
        List<TimelineFrame> in = List.of(
                f(0, true, 5, 0.25f, 12.34f, -45.67f, 170.01f, 0.5, -1.25, 3.999),
                f(2400, false, -3, 0.9f, -179.9f, 89.99f, -10f, -100.0, 0.0, 127.5));
        List<TimelineFrame> out = Timeline.decode(Timeline.encode(in));
        assertEquals(2, out.size());
        for (int i = 0; i < 2; i++) {
            TimelineFrame a = in.get(i), b = out.get(i);
            assertEquals(a.samplePos(), b.samplePos());
            assertEquals(a.playing(), b.playing());
            assertEquals(a.level(), b.level());
            assertEquals(a.strumPhase(), b.strumPhase());
            assertEquals(a.yaw(), b.yaw(), 0.006f);
            assertEquals(a.pitch(), b.pitch(), 0.006f);
            assertEquals(a.bodyYaw(), b.bodyYaw(), 0.006f);
            assertEquals(a.offset().x, b.offset().x, 1.0 / 512 + 1e-9);
            assertEquals(a.offset().y, b.offset().y, 1.0 / 512 + 1e-9);
            assertEquals(a.offset().z, b.offset().z, 1.0 / 512 + 1e-9);
        }
    }

    @Test
    void sampleInterpolates() {
        List<TimelineFrame> fr = List.of(
                f(0, true, 3, 0f, 0f, 0f, 0f, 0, 0, 0),
                f(100, false, 9, 1f, 90f, 10f, 20f, 2, 4, 6));
        TimelineFrame m = Timeline.sample(fr, 50);
        assertEquals(50, m.samplePos());
        assertTrue(m.playing());
        assertEquals(3, m.level());
        assertEquals(0.5f, m.strumPhase(), 1e-6f);
        assertEquals(45f, m.yaw(), 1e-4f);
        assertEquals(5f, m.pitch(), 1e-4f);
        assertEquals(10f, m.bodyYaw(), 1e-4f);
        assertEquals(1.0, m.offset().x, 1e-6);
        assertEquals(2.0, m.offset().y, 1e-6);
        assertEquals(3.0, m.offset().z, 1e-6);
        // 恰好落在后一帧：返回后一帧的值
        assertFalse(Timeline.sample(fr, 100).playing());
        // 角度走最短路径：170 -> -170 经过 180
        List<TimelineFrame> wrap = List.of(
                f(0, true, 0, 0, 170f, 0, 0, 0, 0, 0), f(100, true, 0, 0, -170f, 0, 0, 0, 0, 0));
        assertEquals(180f, Math.abs(Timeline.sample(wrap, 50).yaw()), 1e-3f);
    }

    @Test
    void sampleClampsBeforeFirstAndAfterLast() {
        TimelineFrame a = f(100, true, 1, 0f, 1f, 2f, 3f, 1, 1, 1);
        TimelineFrame b = f(200, false, 2, 1f, 4f, 5f, 6f, 2, 2, 2);
        List<TimelineFrame> fr = List.of(a, b);
        assertEquals(a, Timeline.sample(fr, -50));
        assertEquals(a, Timeline.sample(fr, 100));
        assertEquals(b, Timeline.sample(fr, 200));
        assertEquals(b, Timeline.sample(fr, 99999));
        assertNull(Timeline.sample(List.of(), 0));
        assertEquals(a, Timeline.sample(List.of(a), 12345));
    }

    @Test
    void sizeFor60sAt20HzUnder40KB() {
        List<TimelineFrame> fr = new ArrayList<>();
        for (int i = 0; i < 60 * 20; i++) fr.add(f(i * 2400, true, 1, 0.1f, 1f, 2f, 3f, 0, 0, 0));
        int size = Timeline.encode(fr).length;
        assertTrue(size < 40 * 1024, "size=" + size);
    }

    @Test
    void emptyRoundTrips() throws IOException {
        assertTrue(Timeline.decode(Timeline.encode(List.of())).isEmpty());
    }

    @Test
    void decodeRejectsMalformed() {
        byte[] good = Timeline.encode(List.of(f(0, true, 1, 0, 0, 0, 0, 0, 0, 0), f(10, true, 1, 0, 0, 0, 0, 0, 0, 0)));
        assertThrows(IOException.class, () -> Timeline.decode(new byte[0]));
        byte[] badVer = good.clone();
        badVer[0] = 2;
        assertThrows(IOException.class, () -> Timeline.decode(badVer));
        assertThrows(IOException.class, () -> Timeline.decode(java.util.Arrays.copyOf(good, good.length - 1)));
        assertThrows(IOException.class, () -> Timeline.decode(java.util.Arrays.copyOf(good, good.length + 1)));
        byte[] huge = good.clone();
        huge[1] = 0x7F;
        assertThrows(IOException.class, () -> Timeline.decode(huge));
        byte[] neg = good.clone();
        neg[1] = (byte) 0x80;
        assertThrows(IOException.class, () -> Timeline.decode(neg));
        // samplePos 递减：直接改字节（encode 本身会拒绝）
        byte[] back = good.clone();
        java.nio.ByteBuffer.wrap(back).putInt(5, 99);
        assertThrows(IOException.class, () -> Timeline.decode(back));
        // 未定义的标志位
        byte[] flag = good.clone();
        flag[5 + 4] = 0x02;
        assertThrows(IOException.class, () -> Timeline.decode(flag));
        // strumPhase 非有限值
        for (float bad : new float[]{Float.NaN, Float.POSITIVE_INFINITY}) {
            byte[] nan = good.clone();
            java.nio.ByteBuffer.wrap(nan).putFloat(5 + 6, bad);
            assertThrows(IOException.class, () -> Timeline.decode(nan));
        }
        // 角度越界（200.00 度）
        byte[] ang = good.clone();
        java.nio.ByteBuffer.wrap(ang).putShort(5 + 10, (short) 20000);
        assertThrows(IOException.class, () -> Timeline.decode(ang));
    }

    @Test
    void encodeRejectsDecreasingSamplePosAndNullOffset() {
        assertThrows(IllegalArgumentException.class, () -> Timeline.encode(List.of(
                f(10, true, 1, 0, 0, 0, 0, 0, 0, 0), f(5, true, 1, 0, 0, 0, 0, 0, 0, 0))));
        assertThrows(IllegalArgumentException.class, () -> Timeline.encode(List.of(
                new TimelineFrame(0, true, (byte) 0, 0f, 0f, 0f, 0f, null))));
    }
}
