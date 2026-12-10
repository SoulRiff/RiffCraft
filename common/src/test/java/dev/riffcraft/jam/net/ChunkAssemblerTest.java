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
        assertTrue(a.accept(0, new byte[50]).rejected());
        assertTrue(a.accept(1, new byte[50]).rejected(), "a rejected assembler stays dead");
    }

    @Test
    void rejectsOversizeChunk() {
        ChunkAssembler a = new ChunkAssembler(1 << 20, 30720, "x", 2);
        assertTrue(a.accept(0, new byte[30721]).rejected());
        assertTrue(new ChunkAssembler(1000, 50, "x", 2).accept(0, new byte[0]).rejected());
    }

    @Test
    void rejectsTotalOverLimit() {
        ChunkAssembler a = new ChunkAssembler(100, 60, "x", 3);
        assertEquals(ChunkAssembler.Kind.OK, a.accept(0, new byte[60]).kind());
        assertTrue(a.accept(1, new byte[60]).rejected());
        // 声明的块数 / 总长超过上限，构造时就拒绝，不分配
        assertThrows(IllegalArgumentException.class, () -> new ChunkAssembler(100, 60, "x", 101));
        assertThrows(IllegalArgumentException.class, () -> new ChunkAssembler(Integer.MAX_VALUE, 60, "x", Integer.MAX_VALUE));
        // 超过声明总长也拒绝
        ChunkAssembler b = new ChunkAssembler(1000, 60, "x", 2, 70);
        assertEquals(ChunkAssembler.Kind.OK, b.accept(0, new byte[60]).kind());
        assertTrue(b.accept(1, new byte[20]).rejected());
    }

    @Test
    void rejectsHashMismatch() {
        byte[] d = data(80);
        ChunkAssembler a = new ChunkAssembler(1000, 50, ChunkAssembler.sha256Hex(new byte[]{1}), 2);
        a.accept(0, SongPayloads.split(d, 50).get(0));
        ChunkAssembler.Result r = a.accept(1, SongPayloads.split(d, 50).get(1));
        assertTrue(r.rejected());
        assertTrue(r.reason().contains("sha256"));
        assertThrows(IllegalStateException.class, a::result);
    }

    @Test
    void rejectsDeclaredTotalMismatch() {
        byte[] d = data(80);
        ChunkAssembler a = new ChunkAssembler(1000, 50, ChunkAssembler.sha256Hex(d), 2, 90);
        a.accept(0, SongPayloads.split(d, 50).get(0));
        assertTrue(a.accept(1, SongPayloads.split(d, 50).get(1)).rejected());
    }

    @Test
    void rejectsIndexOutOfRange() {
        ChunkAssembler a = new ChunkAssembler(1000, 50, "x", 2);
        assertTrue(a.accept(2, new byte[5]).rejected());
        assertTrue(new ChunkAssembler(1000, 50, "x", 2).accept(-1, new byte[5]).rejected());
    }

    @Test
    void splitCoversEdges() {
        assertTrue(SongPayloads.split(new byte[0], 10).isEmpty());
        assertEquals(1, SongPayloads.split(new byte[10], 10).size());
        assertEquals(2, SongPayloads.split(new byte[11], 10).size());
        assertEquals(1, SongPayloads.split(new byte[11], 10).get(1).length);
    }
}
