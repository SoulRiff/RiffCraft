package dev.riffcraft.jam.song;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OpusTrackFileTest {
    @Test
    void roundTrip() throws IOException {
        List<byte[]> frames = List.of(new byte[]{1, 2, 3}, new byte[0], new byte[]{(byte) 0xFF, 9});
        byte[] bytes = new OpusTrackFile(4800, frames).encode();
        OpusTrackFile back = OpusTrackFile.decode(bytes);
        assertEquals(4800, back.preSkip());
        assertEquals(3, back.frames().size());
        for (int i = 0; i < 3; i++) assertArrayEquals(frames.get(i), back.frames().get(i));
    }

    @Test
    void rejectsBadMagic() throws IOException {
        byte[] bytes = new OpusTrackFile(0, List.of(new byte[]{1})).encode();
        bytes[0] = 'X';
        assertThrows(IOException.class, () -> OpusTrackFile.decode(bytes));
    }

    @Test
    void rejectsBadVersion() throws IOException {
        byte[] bytes = new OpusTrackFile(0, List.of(new byte[]{1})).encode();
        assertEquals(2, bytes[4]);
        bytes[4] = 3;
        assertThrows(IOException.class, () -> OpusTrackFile.decode(bytes));
        bytes[4] = 1;   // 版本 1 没补编码器延迟：拒收
        assertThrows(IOException.class, () -> OpusTrackFile.decode(bytes));
    }

    @Test
    void rejectsBadPreSkip() throws IOException {
        byte[] bytes = new OpusTrackFile(312, List.of(new byte[]{1})).encode();
        bytes[5] = (byte) 0x80;   // 负数
        assertThrows(IOException.class, () -> OpusTrackFile.decode(bytes));
        bytes[5] = 0; bytes[7] = 0x13; bytes[8] = (byte) 0xC1;   // 4801
        assertThrows(IOException.class, () -> OpusTrackFile.decode(bytes));
        assertThrows(IllegalArgumentException.class, () -> new OpusTrackFile(-1, List.of()));
    }

    @Test
    void rejectsTruncated() throws IOException {
        byte[] bytes = new OpusTrackFile(0, List.of(new byte[]{1, 2, 3}, new byte[]{4, 5})).encode();
        for (int cut : new int[]{0, 3, 8, bytes.length - 1}) {
            byte[] part = Arrays.copyOf(bytes, cut);
            assertThrows(IOException.class, () -> OpusTrackFile.decode(part), "cut=" + cut);
        }
    }

    @Test
    void rejectsHugeFrameCountAndTrailingGarbage() throws IOException {
        byte[] ok = new OpusTrackFile(0, List.of(new byte[]{1})).encode();
        byte[] trailing = Arrays.copyOf(ok, ok.length + 1);
        assertThrows(IOException.class, () -> OpusTrackFile.decode(trailing));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(new byte[]{'R', 'C', 'T', 'K', 2, 0, 0, 0, 0, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
        assertThrows(IOException.class, () -> OpusTrackFile.decode(o.toByteArray()));
    }
}
