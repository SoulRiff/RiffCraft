package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportChunk;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportResult;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 客户端上传：声明、每次 1 块、收到结果就停、发完没回音就放弃。 */
class DiscUploadsTest {
    static final BlockPos BURNER = new BlockPos(1, 2, 3);
    long now = 0;
    final DiscUploads up = new DiscUploads(() -> now);

    static byte[] file(int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) (i * 31);
        return b;
    }

    @Test
    void beginDeclaresSizeChunksAndHash() {
        byte[] f = file(SongPayloads.CHUNK_BYTES * 2 + 5);
        DiscImportBegin b = up.start(BURNER, f);
        assertEquals(BURNER, b.burner());
        assertEquals(f.length, b.totalBytes());
        assertEquals(3, b.chunkCount());
        assertEquals(ChunkAssembler.sha256Hex(f), b.sha256());
        assertTrue(up.active());
        assertEquals(b.uploadId(), up.uploadId());
    }

    @Test
    void oneChunkPerCallInOrderThenNothing() {
        byte[] f = file(SongPayloads.CHUNK_BYTES * 2 + 5);
        DiscImportBegin b = up.start(BURNER, f);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        List<Integer> idx = new ArrayList<>();
        assertEquals(0f, up.progress());
        DiscImportChunk c;
        while ((c = up.nextChunk()) != null) {
            assertEquals(b.uploadId(), c.uploadId());
            idx.add(c.index());
            all.writeBytes(c.data());
        }
        assertEquals(List.of(0, 1, 2), idx);
        assertArrayEquals(f, all.toByteArray());
        assertNull(up.nextChunk());
        assertEquals(1f, up.progress());
        assertTrue(up.active(), "发完了还在等服务器的结果");
    }

    @Test
    void startWhileActiveIsRefused() {
        assertNotNull(up.start(BURNER, file(10)));
        assertNull(up.start(BURNER, file(10)));
    }

    @Test
    void emptyFileIsNeverStarted() {
        assertNull(up.start(BURNER, new byte[0]));
        assertFalse(up.active());
    }

    @Test
    void matchingResultStopsTheUpload() {
        DiscImportBegin b = up.start(BURNER, file(SongPayloads.CHUNK_BYTES * 3));
        assertNotNull(up.nextChunk());
        up.onResult(new DiscImportResult(b.uploadId(), false, "riffcraft.riffsong.error.bad_skin", "2"));
        assertFalse(up.active());
        assertNull(up.nextChunk(), "收到结果就停止发块");
        DiscUploads.Result r = up.lastResult();
        assertFalse(r.ok());
        assertEquals("riffcraft.riffsong.error.bad_skin", r.key());
        assertEquals("2", r.arg());
        assertNotNull(up.start(BURNER, file(10)), "之后可以再来");
        assertNull(up.lastResult(), "新的导入开始时清掉上一次的结果");
    }

    @Test
    void successResultIsKept() {
        DiscImportBegin b = up.start(BURNER, file(10));
        up.nextChunk();
        up.onResult(new DiscImportResult(b.uploadId(), true, DiscService.IMPORTED, "Song"));
        assertTrue(up.lastResult().ok());
        assertEquals("Song", up.lastResult().arg());
        up.clearResult();
        assertNull(up.lastResult(), "开始导出时清掉，状态行才会显示导出的结果");
    }

    @Test
    void otherUploadsResultIsIgnored() {
        up.start(BURNER, file(10));
        up.onResult(new DiscImportResult(new java.util.UUID(9, 9), false, "x", ""));
        assertTrue(up.active());
        assertNull(up.lastResult());
    }

    @Test
    void noAnswerAfterTheLastChunkGivesUp() {
        up.start(BURNER, file(10));
        up.nextChunk();
        now = DiscUploads.NO_RESPONSE_MS - 1;
        up.tick();
        assertTrue(up.active());
        now = DiscUploads.NO_RESPONSE_MS;
        up.tick();
        assertFalse(up.active());
        assertEquals(DiscUploads.NO_RESPONSE, up.lastResult().key());
    }

    @Test
    void cancelDropsWithoutAResult() {
        up.start(BURNER, file(10));
        up.cancel();
        assertFalse(up.active());
        assertNull(up.nextChunk());
        assertNull(up.lastResult());
    }
}
