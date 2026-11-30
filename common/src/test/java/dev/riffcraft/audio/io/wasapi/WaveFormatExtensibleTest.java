package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Memory;
import com.sun.jna.Pointer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 只用 JNA 的 Structure/Memory（Mac 本机 libjnidispatch），不加载任何 Windows 库。 */
class WaveFormatExtensibleTest {
    private static byte[] hex(String s) {
        String[] p = s.trim().split("\\s+");
        byte[] b = new byte[p.length];
        for (int i = 0; i < p.length; i++) b[i] = (byte) Integer.parseInt(p[i], 16);
        return b;
    }

    @Test void sizeIs40AndFieldOffsetsMatchMmreg() {
        WaveFormatExtensible w = new WaveFormatExtensible();
        assertEquals(40, w.size());
        assertEquals(WaveFormatExtensible.SIZE, w.size());
        assertEquals(0, w.offsetOf("wFormatTag"));
        assertEquals(2, w.offsetOf("nChannels"));
        assertEquals(4, w.offsetOf("nSamplesPerSec"));
        assertEquals(8, w.offsetOf("nAvgBytesPerSec"));
        assertEquals(12, w.offsetOf("nBlockAlign"));
        assertEquals(14, w.offsetOf("wBitsPerSample"));
        assertEquals(16, w.offsetOf("cbSize"));
        assertEquals(18, w.offsetOf("wValidBitsPerSample"));
        assertEquals(20, w.offsetOf("dwChannelMask"));
        assertEquals(24, w.offsetOf("subFormat"));
    }

    @Test void float32Stereo48kBytes() {
        WasapiFormat.Format f = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, 48000, 2);
        byte[] expect = hex("FE FF  02 00  80 BB 00 00  00 DC 05 00  08 00  20 00  16 00  20 00  03 00 00 00"
                + "  03 00 00 00 00 00 10 00 80 00 00 AA 00 38 9B 71");
        assertArrayEquals(expect, WaveFormatExtensible.encode(f));
        assertArrayEquals(expect, WaveFormatExtensible.of(f).bytes());
    }

    @Test void int24In32Stereo44k1Bytes() {
        WasapiFormat.Format f = WasapiFormat.of(WasapiFormat.Kind.INT24_IN_32, 44100, 2);
        byte[] expect = hex("FE FF  02 00  44 AC 00 00  20 62 05 00  08 00  20 00  16 00  18 00  03 00 00 00"
                + "  01 00 00 00 00 00 10 00 80 00 00 AA 00 38 9B 71");
        assertArrayEquals(expect, WaveFormatExtensible.encode(f));
        assertArrayEquals(expect, WaveFormatExtensible.of(f).bytes());
    }

    @Test void int16MonoUsesFrontCenterMask() {
        byte[] b = WaveFormatExtensible.encode(WasapiFormat.of(WasapiFormat.Kind.INT16, 48000, 1));
        assertEquals(2, b[12]);        // nBlockAlign
        assertEquals(16, b[14]);       // wBitsPerSample
        assertEquals(16, b[18]);       // wValidBitsPerSample
        assertEquals(4, b[20]);        // SPEAKER_FRONT_CENTER
    }

    // ---- GetMixFormat 解析 ----

    @Test void parsesExtensibleFloatMixFormat() {
        byte[] blob = hex("FE FF  02 00  80 BB 00 00  00 DC 05 00  08 00  20 00  16 00  20 00  03 00 00 00"
                + "  03 00 00 00 00 00 10 00 80 00 00 AA 00 38 9B 71");
        MixFormat m = MixFormat.parse(blob);
        assertTrue(m.extensible());
        assertTrue(m.isFloat());
        assertEquals(2, m.channels());
        assertEquals(48000, m.rate());
        assertEquals(32, m.containerBits());
        assertEquals(32, m.validBits());
        assertEquals(3, m.channelMask());
        assertEquals(WasapiFormat.of(WasapiFormat.Kind.FLOAT32, 48000, 2), m.toFormat().orElseThrow());
    }

    @Test void parsesExtensibleInt24In32() {
        byte[] blob = WaveFormatExtensible.encode(WasapiFormat.of(WasapiFormat.Kind.INT24_IN_32, 44100, 2));
        MixFormat m = MixFormat.parse(blob);
        assertFalse(m.isFloat());
        assertTrue(m.isPcm());
        assertEquals(WasapiFormat.of(WasapiFormat.Kind.INT24_IN_32, 44100, 2), m.toFormat().orElseThrow());
    }

    @Test void parsesPlainWaveFormatExPcm16() {
        // WAVE_FORMAT_PCM, 2ch, 44100, avg 176400 (0x2B110), align 4, 16 bit, cbSize 0
        byte[] blob = hex("01 00  02 00  44 AC 00 00  10 B1 02 00  04 00  10 00  00 00");
        MixFormat m = MixFormat.parse(blob);
        assertFalse(m.extensible());
        assertTrue(m.isPcm());
        assertEquals(16, m.validBits());
        assertEquals(0, m.channelMask());
        assertEquals(WasapiFormat.of(WasapiFormat.Kind.INT16, 44100, 2), m.toFormat().orElseThrow());
    }

    @Test void parsesPlainWaveFormatExFloat() {
        byte[] blob = hex("03 00  01 00  80 BB 00 00  00 EE 02 00  04 00  20 00  00 00");
        MixFormat m = MixFormat.parse(blob);
        assertTrue(m.isFloat());
        assertEquals(WasapiFormat.of(WasapiFormat.Kind.FLOAT32, 48000, 1), m.toFormat().orElseThrow());
    }

    @Test void unknownSubFormatHasNoInternalFormat() {
        byte[] blob = WaveFormatExtensible.encode(WasapiFormat.of(WasapiFormat.Kind.INT16, 48000, 2));
        blob[24] = 0x7F; // 改坏 SubFormat
        MixFormat m = MixFormat.parse(blob);
        assertFalse(m.isPcm());
        assertFalse(m.isFloat());
        assertTrue(m.toFormat().isEmpty());
    }

    @Test void extensibleTagWithShortCbSizeIsRejected() {
        byte[] blob = hex("FE FF  02 00  80 BB 00 00  00 DC 05 00  08 00  20 00  00 00");
        assertThrows(IllegalArgumentException.class, () -> MixFormat.parse(blob));
    }

    @Test void parsesFromNativeMemoryReadingOnlyTheDeclaredLength() {
        byte[] blob = hex("01 00  02 00  44 AC 00 00  10 B1 02 00  04 00  10 00  00 00");
        Memory m = new Memory(blob.length); // 只有 18 字节：读超过就会抛 IndexOutOfBounds
        m.write(0, blob, 0, blob.length);
        assertEquals(WasapiFormat.of(WasapiFormat.Kind.INT16, 44100, 2), MixFormat.read(m).toFormat().orElseThrow());

        byte[] ext = WaveFormatExtensible.encode(WasapiFormat.of(WasapiFormat.Kind.FLOAT32, 48000, 2));
        Memory m2 = new Memory(ext.length);
        m2.write(0, ext, 0, ext.length);
        assertEquals(3, MixFormat.read(m2).channelMask());
    }

    // ---- PROPVARIANT ----

    @Test void propVariantLayout64Bit() {
        assertEquals(24, PropVariant.SIZE_64);
        assertEquals(16, PropVariant.SIZE_32);
        assertEquals(0, PropVariant.VT_OFFSET);
        assertEquals(8, PropVariant.VALUE_OFFSET);
        assertEquals(31, PropVariant.VT_LPWSTR);
        assertEquals(0, PropVariant.VT_EMPTY);
    }

    @Test void readsNulTerminatedUtf16RegardlessOfWcharSize() {
        String name = "Focusrite USB 音频";
        byte[] u = (name + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        Memory m = new Memory(u.length);
        m.write(0, u, 0, u.length);
        assertEquals(name, PropVariant.readUtf16z(m, 1024));
        assertEquals(name, PropVariant.readUtf16z(m, name.length()));      // 正好容下：NUL 在第 len 个单元
        assertNull(PropVariant.readUtf16z(m, name.length() - 1));          // 限长内没有 NUL → 失败，不截断
        assertNull(PropVariant.readUtf16z(m, 4));
        assertNull(PropVariant.readUtf16z(null, 10));
        Memory empty = new Memory(2);
        empty.setShort(0, (short) 0);
        assertEquals("", PropVariant.readUtf16z(empty, 0));
    }

    @Test void readMixFormatAndFreeReturnsFailureInsteadOfThrowingAndAlwaysFrees() {
        java.util.List<Pointer> freed = new java.util.ArrayList<>();
        // EXTENSIBLE 但 cbSize = 0：parse 会抛 IAE
        byte[] bad = hex("FE FF  02 00  80 BB 00 00  00 DC 05 00  08 00  20 00  00 00");
        Memory m = new Memory(bad.length);
        m.write(0, bad, 0, bad.length);
        ComResult<MixFormat> r = WasapiNative.readMixFormatAndFree(m, freed::add);
        assertEquals(WasapiIds.AUDCLNT_E_UNSUPPORTED_FORMAT, r.hr());
        assertNull(r.value());
        assertEquals(java.util.List.of((Pointer) m), freed);

        byte[] ok = WaveFormatExtensible.encode(WasapiFormat.of(WasapiFormat.Kind.FLOAT32, 48000, 2));
        Memory m2 = new Memory(ok.length);
        m2.write(0, ok, 0, ok.length);
        ComResult<MixFormat> r2 = WasapiNative.readMixFormatAndFree(m2, freed::add);
        assertTrue(r2.ok());
        assertEquals(2, freed.size());

        ComResult<MixFormat> r3 = WasapiNative.readMixFormatAndFree(null, freed::add);
        assertEquals(WasapiIds.S_OK, r3.hr());
        assertNull(r3.value());
        assertEquals(2, freed.size()); // null 不释放
    }

    @Test void rawMixFormatRoundTripsThroughStructure() {
        byte[] blob = hex("01 00  02 00  44 AC 00 00  10 B1 02 00  04 00  10 00  00 00");
        WaveFormatExtensible w = WaveFormatExtensible.fromBytes(MixFormat.parse(blob).raw());
        assertArrayEquals(blob, java.util.Arrays.copyOf(w.bytes(), 18));
    }
}
