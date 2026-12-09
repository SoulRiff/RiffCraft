package dev.riffcraft.audio.io.wasapi;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WasapiFormatTest {
    static ByteBuffer buf(int n) { return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); }

    static WasapiFormat.Format fmt(WasapiFormat.Kind k, int ch) { return WasapiFormat.of(k, 48000, ch); }

    /** 每种格式的 1 LSB（以有效位数计）。float 为 0。 */
    static double lsb(WasapiFormat.Format f) { return f.isFloat() ? 0 : Math.pow(2, -(f.validBits() - 1)); }

    @Test void roundTripPerFormat() {
        int n = 1000;
        float[] in = new float[n], out = new float[n];
        for (int i = 0; i < n; i++) in[i] = (float) (0.9 * Math.sin(i * 0.137) * Math.cos(i * 0.011));
        for (WasapiFormat.Kind k : WasapiFormat.Kind.values()) {
            WasapiFormat.Format f = fmt(k, 2);
            ByteBuffer b = buf(n * f.frameBytes());
            WasapiFormat.fromFloat(in, 1f, 1f, b, 0, f, n);
            WasapiFormat.toFloat(b, 0, f, 0, out, n);
            double maxErr = 0;
            for (int i = 0; i < n; i++) maxErr = Math.max(maxErr, Math.abs(out[i] - in[i]));
            if (f.isFloat()) assertEquals(0.0, maxErr, k.name());
            else assertTrue(maxErr < lsb(f), k + " err=" + maxErr);
            // 另一声道（右）也是同样的信号（增益 1）
            WasapiFormat.toFloat(b, 0, f, 1, out, n);
            for (int i = 0; i < n; i++) assertEquals(in[i], out[i], Math.max(lsb(f), 0));
        }
    }

    @Test void gainsAndExtraChannels() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.FLOAT32, 4);
        float[] m = {0.5f, -0.5f};
        ByteBuffer b = buf(2 * f.frameBytes());
        WasapiFormat.fromFloat(m, 1f, 0.5f, b, 0, f, 2);
        float[] o = new float[2];
        WasapiFormat.toFloat(b, 0, f, 0, o, 2); assertArrayEquals(new float[]{0.5f, -0.5f}, o);
        WasapiFormat.toFloat(b, 0, f, 1, o, 2); assertArrayEquals(new float[]{0.25f, -0.25f}, o);
        WasapiFormat.toFloat(b, 0, f, 2, o, 2); assertArrayEquals(new float[]{0f, 0f}, o);
    }

    @Test void monoDeviceUsesAverageGain() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.FLOAT32, 1);
        ByteBuffer b = buf(f.frameBytes());
        WasapiFormat.fromFloat(new float[]{0.5f}, 1f, 0f, b, 0, f, 1);
        float[] o = new float[1];
        WasapiFormat.toFloat(b, 0, f, 0, o, 1);
        assertEquals(0.25f, o[0]);
    }

    @Test void clipsToRange() {
        float[] in = {2f, -2f, 1f, -1f, Float.NaN};
        for (WasapiFormat.Kind k : WasapiFormat.Kind.values()) {
            WasapiFormat.Format f = fmt(k, 2);
            ByteBuffer b = buf(5 * f.frameBytes());
            WasapiFormat.fromFloat(in, 1f, 1f, b, 0, f, 5);
            float[] o = new float[5];
            WasapiFormat.toFloat(b, 0, f, 0, o, 5);
            assertEquals(1f, o[0], lsb(f), k + " +clip");
            assertEquals(-1f, o[1], 0f, k + " -clip");
            assertEquals(1f, o[2], lsb(f));
            assertEquals(-1f, o[3], 0f);
            assertEquals(0f, o[4], 0f, k + " NaN");
        }
    }

    @Test void int16SignAndExactValues() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.INT16, 1);
        ByteBuffer b = buf(4 * 2);
        WasapiFormat.fromFloat(new float[]{0.5f, -0.5f, 1f, -1f}, 1f, 1f, b, 0, f, 4);
        assertEquals(16384, b.getShort(0));
        assertEquals(-16384, b.getShort(2));
        assertEquals(32767, b.getShort(4));
        assertEquals(-32768, b.getShort(6));
    }

    @Test void roundHalfAwayFromZero() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.INT16, 1);
        ByteBuffer b = buf(4);
        // 0.5 LSB = 1/65536
        WasapiFormat.fromFloat(new float[]{1f / 65536f, -1f / 65536f}, 1f, 1f, b, 0, f, 2);
        assertEquals(1, b.getShort(0));
        assertEquals(-1, b.getShort(2));
    }

    @Test void int24In32IsLeftAlignedAndSignCorrect() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.INT24_IN_32, 1);
        assertEquals(24, f.validBits());
        assertEquals(4, f.containerBytes());
        ByteBuffer b = buf(8);
        WasapiFormat.fromFloat(new float[]{0.5f, -0.5f}, 1f, 1f, b, 0, f, 2);
        assertEquals(0x400000 << 8, b.getInt(0));
        assertEquals(-(0x400000) << 8, b.getInt(4));
        assertEquals(0, b.get(0)); // 低字节恒为 0
        // 低 8 位垃圾位不影响读取
        b.putInt(0, (0x400000 << 8) | 0xAB);
        float[] o = new float[1];
        WasapiFormat.toFloat(b, 0, f, 0, o, 1);
        assertEquals(0.5f, o[0]);
        b.putInt(0, 0x80000000);
        WasapiFormat.toFloat(b, 0, f, 0, o, 1);
        assertEquals(-1f, o[0]);
    }

    @Test void int24PackedIsThreeBytesLittleEndian() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.INT24, 2);
        assertEquals(3, f.containerBytes());
        assertEquals(6, f.frameBytes());
        ByteBuffer b = buf(6);
        WasapiFormat.fromFloat(new float[]{-0.5f}, 1f, 1f, b, 0, f, 1);
        // -0.5 -> -4194304 = 0xC00000
        assertEquals((byte) 0x00, b.get(0));
        assertEquals((byte) 0x00, b.get(1));
        assertEquals((byte) 0xC0, b.get(2));
        float[] o = new float[1];
        WasapiFormat.toFloat(b, 0, f, 1, o, 1);
        assertEquals(-0.5f, o[0]);
    }

    @Test void honoursByteOffsetAndBufferOrderIndependence() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.INT32, 2);
        ByteBuffer b = ByteBuffer.allocate(64).order(ByteOrder.BIG_ENDIAN); // 应无视缓冲区自身字节序
        WasapiFormat.fromFloat(new float[]{0.25f}, 1f, 1f, b, 16, f, 1);
        float[] o = new float[1];
        WasapiFormat.toFloat(b, 16, f, 0, o, 1);
        assertEquals(0.25f, o[0]);
        assertEquals(0x20000000, Integer.reverseBytes(b.getInt(16)));
    }

    @Test void negotiationPrefersFloatAt48k() {
        Optional<WasapiFormat.Format> r = WasapiFormat.negotiate(new int[]{44100, 48000}, 2, x -> true);
        assertEquals(WasapiFormat.Kind.FLOAT32, r.get().kind());
        assertEquals(48000, r.get().rate());
        assertEquals(2, r.get().channels());
    }

    @Test void negotiationOrderIsFloatInt32Int24in32Int24Int16() {
        List<WasapiFormat.Kind> seen = new ArrayList<>();
        WasapiFormat.negotiate(new int[]{48000}, 2, f -> { seen.add(f.kind()); return false; });
        assertEquals(List.of(WasapiFormat.Kind.FLOAT32, WasapiFormat.Kind.INT32, WasapiFormat.Kind.INT24_IN_32,
                WasapiFormat.Kind.INT24, WasapiFormat.Kind.INT16), seen);
    }

    @Test void negotiationPrefers48kThen44kThenOthersAndFallsBackToInt16() {
        List<Integer> rates = new ArrayList<>();
        Optional<WasapiFormat.Format> r = WasapiFormat.negotiate(new int[]{96000, 44100, 48000}, 2,
                f -> { if (!rates.contains(f.rate())) rates.add(f.rate()); return f.kind() == WasapiFormat.Kind.INT16 && f.rate() == 44100; });
        assertEquals(List.of(48000, 44100), rates);
        assertEquals(WasapiFormat.Kind.INT16, r.get().kind());
        assertEquals(44100, r.get().rate());
    }

    @Test void negotiationOnlyInt16() {
        Optional<WasapiFormat.Format> r = WasapiFormat.negotiate(new int[]{48000}, 2, f -> f.kind() == WasapiFormat.Kind.INT16);
        assertEquals(WasapiFormat.Kind.INT16, r.get().kind());
    }

    @Test void negotiationNoneSupported() {
        assertTrue(WasapiFormat.negotiate(new int[]{48000}, 2, f -> false).isEmpty());
        assertTrue(WasapiFormat.negotiate(new int[]{}, 2, f -> true).isEmpty());
    }

    @Test void formatFieldsForWaveFormatExtensible() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.INT24_IN_32, 2);
        assertEquals(4, f.containerBytes());
        assertEquals(24, f.validBits());
        assertFalse(f.isFloat());
        assertEquals(8, f.frameBytes());
        WasapiFormat.Format g = fmt(WasapiFormat.Kind.FLOAT32, 2);
        assertTrue(g.isFloat());
        assertEquals(32, g.validBits());
    }

    @Test void conversionsAllocateNothing() {
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        int n = 512;
        float[] mono = new float[n];
        for (int i = 0; i < n; i++) mono[i] = (float) Math.sin(i * 0.1);
        float[] out = new float[n];
        long id = Thread.currentThread().getId();
        com.sun.management.ThreadMXBean tm = mx;
        for (WasapiFormat.Kind k : WasapiFormat.Kind.values()) {
            WasapiFormat.Format f = fmt(k, 2);
            ByteBuffer b = buf(n * f.frameBytes());
            for (int w = 0; w < 200; w++) { // 预热
                WasapiFormat.fromFloat(mono, 1f, 0.7f, b, 0, f, n);
                WasapiFormat.toFloat(b, 0, f, 0, out, n);
            }
            long before = tm.getThreadAllocatedBytes(id);
            for (int r = 0; r < 100; r++) {
                WasapiFormat.fromFloat(mono, 1f, 0.7f, b, 0, f, n);
                WasapiFormat.toFloat(b, 0, f, 1, out, n);
            }
            long used = tm.getThreadAllocatedBytes(id) - before;
            assertTrue(used <= 1024, k + " allocated " + used);
        }
    }

    @Test void channelMasks() {
        assertEquals(0x4, fmt(WasapiFormat.Kind.INT16, 1).channelMask());
        assertEquals(0x3, fmt(WasapiFormat.Kind.INT16, 2).channelMask());
        assertEquals(0x33, fmt(WasapiFormat.Kind.INT16, 4).channelMask());
        assertEquals(0x3F, fmt(WasapiFormat.Kind.INT16, 6).channelMask());
        assertEquals(0x63F, fmt(WasapiFormat.Kind.INT16, 8).channelMask());
    }

    @Test void channelIndexIsClamped() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.INT16, 2);
        ByteBuffer b = buf(f.frameBytes());
        WasapiFormat.fromFloat(new float[]{0.5f}, 1f, 0.25f, b, 0, f, 1);
        float[] o = new float[1];
        assertDoesNotThrow(() -> WasapiFormat.toFloat(b, 0, f, 7, o, 1));
        assertEquals(0.125f, o[0]); // 声道 1 = 0.5*0.25
    }

    @Test void packedInt24Negative() {
        WasapiFormat.Format f = fmt(WasapiFormat.Kind.INT24, 1);
        ByteBuffer b = buf(3);
        b.put(0, (byte) 0x81).put(1, (byte) 0x80).put(2, (byte) 0xFF);
        float[] o = new float[1];
        WasapiFormat.toFloat(b, 0, f, 0, o, 1);
        assertEquals(-32639 / 8388608f, o[0]);
    }

    @Test void directBufferPositionAndLimitUnchanged() {
        for (WasapiFormat.Kind k : WasapiFormat.Kind.values()) {
            WasapiFormat.Format f = fmt(k, 2);
            ByteBuffer b = ByteBuffer.allocateDirect(16 * f.frameBytes());
            b.position(5).limit(8 * f.frameBytes() + 5);
            float[] m = new float[8];
            WasapiFormat.fromFloat(m, 1f, 1f, b, 0, f, 8);
            WasapiFormat.toFloat(b, 0, f, 0, m, 8);
            assertEquals(5, b.position());
            assertEquals(8 * f.frameBytes() + 5, b.limit());
        }
    }
}
