package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin;
import dev.riffcraft.jam.disc.DiscPayloads.DiscExportChunk;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 客户端收导出：收齐、校验哈希、严格解析，再按歌名原子写到 riffcraft/songs，重名加 -n。 */
class DiscDownloadsTest {
    @TempDir Path dir;
    final List<DiscDownloads.Result> results = new ArrayList<>();

    /** 假时钟（毫秒），测期望超时用。 */
    final java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong(1000);

    DiscDownloads downloads() { return new DiscDownloads(dir, Runnable::run, results::add, clock::get); }

    List<String> names() throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) { return s.map(p -> p.getFileName().toString()).sorted().toList(); }
    }

    static byte[] file(String name) {
        RiffSong s = RiffSongFixtures.small();
        return RiffSongFile.write(new RiffSong(name, s.bpm(), s.bars(), s.metronome(), Direction.NORTH, s.tracks()));
    }

    static void send(DiscDownloads d, byte[] data, String sha) {
        d.expect();   // 界面发出导出请求
        UUID id = UUID.randomUUID();
        List<byte[]> chunks = SongPayloads.split(data, SongPayloads.CHUNK_BYTES);
        d.onBegin(new DiscExportBegin(id, data.length, chunks.size(), sha));
        for (int i = 0; i < chunks.size(); i++) d.onChunk(new DiscExportChunk(id, i, chunks.get(i)));
    }

    @Test
    void writesSanitisedAtomicUnique() throws IOException {
        DiscDownloads d = downloads();
        byte[] f = file("../../evil");
        send(d, f, ChunkAssembler.sha256Hex(f));
        send(d, f, ChunkAssembler.sha256Hex(f));
        assertEquals(List.of("evil-2.riffsong", "evil.riffsong"), names());
        assertArrayEquals(f, Files.readAllBytes(dir.resolve("evil.riffsong")));
        assertEquals(2, results.size());
        assertNotNull(results.get(0).file());
        assertNull(results.get(0).error());
        assertEquals(-1f, d.progress(), "nothing in flight once written");
    }

    @Test
    void hashMismatchWritesNothing() throws IOException {
        DiscDownloads d = downloads();
        byte[] f = file("Song");
        send(d, f, ChunkAssembler.sha256Hex(new byte[]{1, 2, 3}));
        assertEquals(List.of(), names());
        assertEquals(1, results.size());
        assertNull(results.get(0).file());
        assertNotNull(results.get(0).error());
    }

    @Test
    void unparsableWritesNothing() throws IOException {
        DiscDownloads d = downloads();
        byte[] junk = new byte[40000];
        for (int i = 0; i < junk.length; i++) junk[i] = (byte) (i * 31);
        send(d, junk, ChunkAssembler.sha256Hex(junk));
        assertEquals(List.of(), names());
        assertEquals(1, results.size());
        assertNull(results.get(0).file());
        assertEquals("riffcraft.riffsong.error.bad_magic", results.get(0).error());
    }

    @Test
    void progressAndStrayChunksIgnored() throws IOException {
        DiscDownloads d = downloads();
        d.expect();
        byte[] f = file("Two");
        byte[] big = new byte[SongPayloads.CHUNK_BYTES * 3];
        System.arraycopy(f, 0, big, 0, f.length);
        UUID id = UUID.randomUUID();
        d.onBegin(new DiscExportBegin(id, big.length, 3, ChunkAssembler.sha256Hex(big)));
        assertEquals(0f, d.progress());
        d.onChunk(new DiscExportChunk(UUID.randomUUID(), 0, new byte[]{1}));   // 别的传输：不理
        d.onChunk(new DiscExportChunk(id, 0, java.util.Arrays.copyOfRange(big, 0, SongPayloads.CHUNK_BYTES)));
        assertEquals(1f / 3, d.progress(), 1e-6);
        d.clear();
        assertEquals(-1f, d.progress());
        assertEquals(List.of(), names());
    }

    /** 发一个 Begin（不先 expect），返回传输 id。 */
    UUID begin(DiscDownloads d, byte[] data) {
        UUID id = UUID.randomUUID();
        d.onBegin(new DiscExportBegin(id, data.length, SongPayloads.split(data, SongPayloads.CHUNK_BYTES).size(), ChunkAssembler.sha256Hex(data)));
        return id;
    }

    @Test
    void unsolicitedBeginIgnored() throws IOException {
        DiscDownloads d = downloads();
        byte[] f = file("Rogue");
        UUID id = begin(d, f);
        assertEquals(-1f, d.progress(), "no request pending: nothing starts");
        d.onChunk(new DiscExportChunk(id, 0, f));
        assertEquals(List.of(), names());
        assertEquals(List.of(), results);
    }

    @Test
    void expectedBeginAcceptedThenOnlyOnce() throws IOException {
        DiscDownloads d = downloads();
        byte[] f = new byte[SongPayloads.CHUNK_BYTES * 2];
        d.expect();
        begin(d, f);
        assertEquals(0f, d.progress());
        UUID second = begin(d, f);   // 同时只收一个：第二个 Begin 不顶掉
        d.onChunk(new DiscExportChunk(second, 0, new byte[]{1}));
        assertEquals(0f, d.progress());
    }

    @Test
    void expectationConsumedByTransfer() throws IOException {
        DiscDownloads d = downloads();
        byte[] f = file("Once");
        send(d, f, ChunkAssembler.sha256Hex(f));
        assertEquals(1, results.size());
        begin(d, f);   // 上一个导出收完了，期望已用掉
        assertEquals(-1f, d.progress());
    }

    @Test
    void expiredExpectationIgnored() {
        DiscDownloads d = downloads();
        d.expect();
        clock.addAndGet(DiscDownloads.EXPECT_MS + 1);
        begin(d, file("Late"));
        assertEquals(-1f, d.progress());
    }

    /** 服务器把 maxBytesPerSong 调高之后，大唱片也要能导出：上限跟着这台服务器走，不是写死的 8 MiB。 */
    @Test
    void limitFollowsTheServer() {
        int big = DiscDownloads.MAX_BYTES + 1;
        DiscDownloads d = downloads();
        d.expect(big);
        d.onBegin(new DiscExportBegin(UUID.randomUUID(), big, (big + SongPayloads.CHUNK_BYTES - 1) / SongPayloads.CHUNK_BYTES, "0".repeat(64)));
        assertEquals(0f, d.progress());
        assertEquals(List.of(), results);
        d.expect(1);   // 上限调低之前刻的唱片照样能导出：不会低于默认上限
        begin(d, file("Old"));
        assertEquals(0f, d.progress());
    }

    @Test
    void oversizeRejected() throws IOException {
        DiscDownloads d = downloads();
        d.expect();
        d.onBegin(new DiscExportBegin(UUID.randomUUID(), DiscDownloads.MAX_BYTES + 1, (DiscDownloads.MAX_BYTES + SongPayloads.CHUNK_BYTES) / SongPayloads.CHUNK_BYTES + 1, "0".repeat(64)));
        assertEquals(-1f, d.progress());
        assertEquals(List.of(), names());
        assertEquals(1, results.size());
        assertNotNull(results.get(0).error());
    }
}
