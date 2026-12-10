package dev.riffcraft.jam.net;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ChunkAssemblerTest {
    private static byte[] data(int n) {
        byte[] b = new byte[n];
        new Random(7).nextBytes(b);
        return b;
    }

    @Test
    void reassemblesOutOfOrder() {
        byte[] d = data(100_000);
        List<byte[]> parts = SongPayloads.split(d, 30720);
        assertEquals(4, parts.size());
        ChunkAssembler a = new ChunkAssembler(1 << 20, 30720, ChunkAssembler.sha256Hex(d), 4);
        assertEquals(ChunkAssembler.Kind.OK, a.accept(2, parts.get(2)).kind());
        assertEquals(ChunkAssembler.Kind.OK, a.accept(0, parts.get(0)).kind());
        assertEquals(ChunkAssembler.Kind.OK, a.accept(3, parts.get(3)).kind());
        assertEquals(ChunkAssembler.Kind.DONE, a.accept(1, parts.get(1)).kind());
        assertArrayEquals(d, a.result());
    }

    @Test
    void rejectsDuplicateIndex() {
        byte[] d = data(100);
        ChunkAssembler a = new ChunkAssembler(1000, 50, ChunkAssembler.sha256Hex(d), 2);
        assertEquals(ChunkAssembler.Kind.OK, a.accept(0, new byte[50]).kind());
        assertEquals("duplicate index: 0", a.accept(0, new byte[50]).reason());
        assertEquals("finished", a.accept(1, new byte[50]).reason(), "a rejected assembler stays dead");
    }

    @Test
    void rejectsOversizeChunk() {
        ChunkAssembler a = new ChunkAssembler(1 << 20, 30720, "x", 2);
        assertEquals("chunk too large: 30721", a.accept(0, new byte[30721]).reason());
        assertEquals("empty chunk", new ChunkAssembler(1000, 50, "x", 2).accept(0, new byte[0]).reason());
    }

    @Test
    void rejectsTotalOverLimit() {
        ChunkAssembler a = new ChunkAssembler(100, 60, "x", 3);
        assertEquals(ChunkAssembler.Kind.OK, a.accept(0, new byte[60]).kind());
        assertEquals("total over limit 100", a.accept(1, new byte[60]).reason());
        // 声明的块数 / 总长超过上限，构造时就拒绝，不分配
        assertThrows(IllegalArgumentException.class, () -> new ChunkAssembler(100, 60, "x", 101));
        assertThrows(IllegalArgumentException.class, () -> new ChunkAssembler(Integer.MAX_VALUE, 60, "x", Integer.MAX_VALUE));
        // 超过声明总长也拒绝
        ChunkAssembler b = new ChunkAssembler(1000, 60, "x", 2, 70);
        assertEquals(ChunkAssembler.Kind.OK, b.accept(0, new byte[60]).kind());
        assertEquals("total over declared 70", b.accept(1, new byte[20]).reason());
    }

    @Test
    void rejectsHashMismatch() {
        byte[] d = data(80);
        ChunkAssembler a = new ChunkAssembler(1000, 50, ChunkAssembler.sha256Hex(new byte[]{1}), 2);
        a.accept(0, SongPayloads.split(d, 50).get(0));
        ChunkAssembler.Result r = a.accept(1, SongPayloads.split(d, 50).get(1));
        assertTrue(r.rejected());
        assertEquals("sha256 mismatch", r.reason());
        assertThrows(IllegalStateException.class, a::result);
    }

    @Test
    void rejectsDeclaredTotalMismatch() {
        byte[] d = data(80);
        ChunkAssembler a = new ChunkAssembler(1000, 50, ChunkAssembler.sha256Hex(d), 2, 90);
        a.accept(0, SongPayloads.split(d, 50).get(0));
        assertEquals("total 80 != declared 90", a.accept(1, SongPayloads.split(d, 50).get(1)).reason());
    }

    @Test
    void rejectsIndexOutOfRange() {
        ChunkAssembler a = new ChunkAssembler(1000, 50, "x", 2);
        assertEquals("index out of range: 2", a.accept(2, new byte[5]).reason());
        assertEquals("index out of range: -1", new ChunkAssembler(1000, 50, "x", 2).accept(-1, new byte[5]).reason());
    }

    @Test
    void splitCoversEdges() {
        assertTrue(SongPayloads.split(new byte[0], 10).isEmpty());
        assertEquals(1, SongPayloads.split(new byte[10], 10).size());
        assertEquals(2, SongPayloads.split(new byte[11], 10).size());
        assertEquals(1, SongPayloads.split(new byte[11], 10).get(1).length);
    }
}
