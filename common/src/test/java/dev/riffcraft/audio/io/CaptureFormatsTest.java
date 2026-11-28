package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CaptureFormatsTest {
    @Test
    void triesStereoThenMultichannelThenMono() {
        List<CaptureFormats.Format> f = CaptureFormats.ATTEMPTS;
        assertEquals(List.of(2, 4, 6, 8, 1), f.stream().map(CaptureFormats.Format::channels).toList());
        assertEquals(0x1103, f.get(0).alFormat());   // AL_FORMAT_STEREO16
        assertEquals(0x1205, f.get(1).alFormat());   // AL_FORMAT_QUAD16
        assertEquals(0x120B, f.get(2).alFormat());   // AL_FORMAT_51CHN16
        assertEquals(0x1211, f.get(3).alFormat());   // AL_FORMAT_71CHN16
        assertEquals(0x1101, f.get(4).alFormat());   // AL_FORMAT_MONO16
    }

    @Test
    void selectedChannelStaysInsideStream() {
        short[] quad = {1, 2, 3, 4, 5, 6, 7, 8};   // 两帧 4 声道
        float[] out = new float[2];
        PcmCodec.extractChannel(quad, 4, 1, 32768f, out, 2);
        assertArrayEquals(new float[]{2, 6}, out);
    }
}
