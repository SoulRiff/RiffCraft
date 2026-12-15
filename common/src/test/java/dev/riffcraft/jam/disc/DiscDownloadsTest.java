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

    DiscDownloads downloads() { return new DiscDownloads(dir, Runnable::run, results::add); }

    List<String> names() throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) { return s.map(p -> p.getFileName().toString()).sorted().toList(); }
    }

    static byte[] file(String name) {
        RiffSong s = RiffSongFixtures.small();
        return RiffSongFile.write(new RiffSong(name, s.bpm(), s.bars(), s.metronome(), Direction.NORTH, s.tracks()));
    }

    static void send(DiscDownloads d, byte[] data, String sha) {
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
}
