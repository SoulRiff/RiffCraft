package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

/** 远程混音（交错立体声 float）→ 设备格式：int16 / float32 / 多声道（按 dwChannelMask 放左右）/ 单声道下混。 */
class WasapiFormatStereoTest {
    private static final float[] LR = {0.5f, -0.25f, 1.5f, Float.NaN};   // 两帧；第二帧要限幅 / NaN → 0

    private static float back(ByteBuffer b, WasapiFormat.Format f, int frame, int ch) {
        float[] o = new float[1];
        WasapiFormat.toFloat(b, frame * f.frameBytes(), f, ch, o, 1);
        return o[0];
    }

    @Test void int16Stereo() {
        WasapiFormat.Format f = WasapiFormat.of(WasapiFormat.Kind.INT16, 48000, 2);
        ByteBuffer b = ByteBuffer.allocate(2 * f.frameBytes());
        int[] s = WasapiFormat.stereoSlots(2, 0x3);
        WasapiFormat.fromStereo(LR, b, 0, f, 2, s[0], s[1]);
        assertEquals(16384, (b.get(0) & 0xff) | (b.get(1) << 8), "0.5 -> 16384, little-endian");
        assertEquals(0.5f, back(b, f, 0, 0), 1e-4);
        assertEquals(-0.25f, back(b, f, 0, 1), 1e-4);
        assertEquals(32767 / 32768f, back(b, f, 1, 0), 1e-4, "clipped");
        assertEquals(0f, back(b, f, 1, 1), "NaN -> 0");
    }

    @Test void float32Stereo() {
        WasapiFormat.Format f = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, 48000, 2);
        ByteBuffer b = ByteBuffer.allocate(2 * f.frameBytes());
        WasapiFormat.fromStereo(LR, b, 0, f, 2, 0, 1);
        assertEquals(0.5f, back(b, f, 0, 0));
        assertEquals(-0.25f, back(b, f, 0, 1));
        assertEquals(1f, back(b, f, 1, 0));
    }

    @Test void fivePointOneGetsLeftRightOnFrontPairAndSilenceElsewhere() {
        int[] s = WasapiFormat.stereoSlots(6, 0x3F);
        assertArrayEquals(new int[]{0, 1}, s);
        WasapiFormat.Format f = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, 48000, 6);
        ByteBuffer b = ByteBuffer.allocate(2 * f.frameBytes());
        for (int i = 0; i < b.capacity(); i++) b.put(i, (byte) 0x55);   // 垃圾：必须被覆盖成静音
        WasapiFormat.fromStereo(LR, b, 0, f, 2, s[0], s[1]);
        assertEquals(0.5f, back(b, f, 0, 0));
        assertEquals(-0.25f, back(b, f, 0, 1));
        for (int c = 2; c < 6; c++) assertEquals(0f, back(b, f, 0, c), "channel " + c);
    }

    @Test void sevenPointOneInt24In32() {
        int[] s = WasapiFormat.stereoSlots(8, 0x63F);
        WasapiFormat.Format f = WasapiFormat.of(WasapiFormat.Kind.INT24_IN_32, 48000, 8);
        ByteBuffer b = ByteBuffer.allocate(f.frameBytes());
        WasapiFormat.fromStereo(LR, b, 0, f, 1, s[0], s[1]);
        assertEquals(0.5f, back(b, f, 0, 0), 1e-6);
        assertEquals(-0.25f, back(b, f, 0, 1), 1e-6);
        assertEquals(0f, back(b, f, 0, 7));
    }

    @Test void monoDeviceGetsTheDownmix() {
        assertArrayEquals(new int[]{0, 0}, WasapiFormat.stereoSlots(1, 0x4));
        WasapiFormat.Format f = WasapiFormat.of(WasapiFormat.Kind.INT16, 48000, 1);
        ByteBuffer b = ByteBuffer.allocate(f.frameBytes());
        WasapiFormat.fromStereo(LR, b, 0, f, 1, 0, 0);
        assertEquals(0.125f, back(b, f, 0, 0), 1e-4);
    }

    @Test void layoutsWithoutFrontPairUseCentreOrFirstTwo() {
        assertArrayEquals(new int[]{0, 0}, WasapiFormat.stereoSlots(3, 0x4 | 0x8 | 0x100), "FC + LFE + BC: downmix into FC (slot 0)");
        assertArrayEquals(new int[]{1, 1}, WasapiFormat.stereoSlots(3, 0x2 | 0x4 | 0x8),
                "FR + FC + LFE (no FL): downmix into FC at slot 1");
        assertArrayEquals(new int[]{0, 1}, WasapiFormat.stereoSlots(2, 0), "unspecified mask");
        assertArrayEquals(new int[]{0, 1}, WasapiFormat.stereoSlots(2, 0x30), "back pair only");
        assertArrayEquals(new int[]{0, 1}, WasapiFormat.stereoSlots(3, 0x7), "FL FR FC");
    }
}
