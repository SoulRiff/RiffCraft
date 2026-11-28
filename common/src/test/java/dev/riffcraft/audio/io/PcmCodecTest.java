package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PcmCodecTest {
    private static byte[] le16(short... s) {
        byte[] b = new byte[s.length * 2];
        for (int i = 0; i < s.length; i++) {
            b[i * 2] = (byte) s[i];
            b[i * 2 + 1] = (byte) (s[i] >> 8);
        }
        return b;
    }

    @Test
    void extractChannel_picksRightChannelAndScales() {
        byte[] in = le16((short) 16384, (short) -32768, (short) 0, (short) 8192);
        float[] out = new float[2];
        PcmCodec.extractChannel(in, 2, 1, 2f, out, 2);
        assertEquals(-2.0f, out[0], 1e-4);
        assertEquals(0.5f, out[1], 1e-4);
    }

    @Test
    void extractChannel_shortArray() {
        short[] in = {16384, -32768, 0, 8192};
        float[] out = new float[2];
        PcmCodec.extractChannel(in, 2, 0, 1f, out, 2);
        assertEquals(0.5f, out[0], 1e-4);
        assertEquals(0f, out[1], 1e-4);
    }

    @Test
    void softLimit_isIdentityBelowKneeAndBoundedAbove() {
        assertEquals(0.5f, PcmCodec.softLimit(0.5f));
        float hi = PcmCodec.softLimit(5f);
        assertTrue(hi <= 1.0f && hi > 0.99f, "was " + hi);
        assertEquals(-hi, PcmCodec.softLimit(-5f));
    }

    @Test
    void toStereo16_appliesGainsAndClamps() {
        short[] out = new short[2];
        PcmCodec.toStereo16(new float[]{0.5f}, 1f, 0f, out, 1);
        assertEquals(16383, out[0]);
        assertEquals(0, out[1]);
        PcmCodec.toStereo16(new float[]{3f}, 1f, 1f, out, 1);
        assertTrue(out[0] <= 32767 && out[0] > 32000, "was " + out[0]);
    }

    @Test
    void peak_returnsMaxAbs() {
        assertEquals(0.7f, PcmCodec.peak(new float[]{0.1f, -0.7f, 0.3f}, 3));
    }
}
