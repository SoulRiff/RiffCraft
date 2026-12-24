package dev.riffcraft.jam.song;

import dev.riffcraft.ServerConfig;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class SongStoreTest {
    @TempDir Path dir;

    @BeforeEach
    void useTempConfig() { ServerConfig.reloadFrom(dir.resolve("cfg")); }

    static TrackMeta track(UUID id) {
        return new TrackMeta(id, UUID.randomUUID(), "Kai", "ab".repeat(32), 1234, 96000, 0.8f, false, true,
                new Vec3(1.5, 0, -2), 90f, "riffcraft:strat", 0xFF8800, 0x112233, true,
                new byte[]{(byte) 0x89, 'P', 'N', 'G', 0, 1}, "tex-value", true);
    }

    static Song song() {
        UUID leader = UUID.randomUUID();
        return new Song(UUID.randomUUID(), "夜曲 \"Nocturne\"", 120, 4, true, leader,
                Set.of(leader, UUID.randomUUID()), List.of(track(UUID.randomUUID()), track(UUID.randomUUID())), 123456789L);
    }

    @Test
    void roundTripsSongJson() {
        SongStore store = new SongStore(dir);
        Song s = song();
        store.save(s);
        assertEquals(Optional.of(s), store.load(s.id()));
        assertTrue(Files.isRegularFile(dir.resolve(s.id().toString()).resolve("song.json")));
    }

    @Test
    void survivesReload() {
        Song s = song();
        new SongStore(dir).save(s);
        assertEquals(Optional.of(s), new SongStore(dir).load(s.id()));
    }

    @Test
    void loadMissingOrCorruptIsEmpty() throws IOException {
        SongStore store = new SongStore(dir);
        assertTrue(store.load(UUID.randomUUID()).isEmpty());
        Song s = song();
        store.save(s);
        Files.writeString(dir.resolve(s.id().toString()).resolve("song.json"), "{not json");
        assertTrue(store.load(s.id()).isEmpty());
    }

    @Test
    void atomicSaveLeavesNoPartialOnCrash() throws IOException {
        Song old = song();
        new SongStore(dir).save(old);
        Path file = dir.resolve(old.id().toString()).resolve("song.json");
        byte[] before = Files.readAllBytes(file);

        SongStore crashing = new SongStore(dir, (from, to) -> { throw new IOException("boom"); });
        assertThrows(RuntimeException.class, () -> crashing.save(old.withName("new name")));

        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(Optional.of(old), new SongStore(dir).load(old.id()));
        try (Stream<Path> files = Files.list(file.getParent())) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), "tmp 残留");
        }
    }

    @Test
    void tracksAndTimelinesRoundTrip() {
        SongStore store = new SongStore(dir);
        UUID song = UUID.randomUUID(), t = UUID.randomUUID();
        byte[] audio = "opus-data".getBytes(StandardCharsets.UTF_8);
        byte[] tl = {1, 2, 3, 4};
        store.writeTrack(song, t, audio);
        store.writeTimeline(song, t, tl);
        assertArrayEquals(audio, store.readTrack(song, t));
        assertArrayEquals(tl, store.readTimeline(song, t));
        assertTrue(Files.exists(dir.resolve(song.toString()).resolve(t + ".opus")));
        assertTrue(Files.exists(dir.resolve(song.toString()).resolve(t + ".timeline")));
        assertThrows(RuntimeException.class, () -> store.readTrack(song, UUID.randomUUID()));
    }

    @Test
    void deleteTrackRemovesFiles() {
        SongStore store = new SongStore(dir);
        UUID song = UUID.randomUUID(), t = UUID.randomUUID();
        store.writeTrack(song, t, new byte[]{1});
        store.writeTimeline(song, t, new byte[]{2});
        store.deleteTrack(song, t);
        assertFalse(Files.exists(dir.resolve(song.toString()).resolve(t + ".opus")));
        assertFalse(Files.exists(dir.resolve(song.toString()).resolve(t + ".timeline")));
        store.deleteTrack(song, t); // 重复删除不抛
    }

    @Test
    void orphanThenPurgeAfter7Days() {
        SongStore store = new SongStore(dir);
        Song s = song();
        store.save(s);
        store.writeTrack(s.id(), s.tracks().get(0).id(), new byte[]{1});
        Instant t0 = Instant.now();
        store.orphan(s.id());
        assertTrue(store.load(s.id()).isEmpty(), "孤立后不再被正常加载");
        assertTrue(Files.isDirectory(dir.resolve("orphaned").resolve(s.id().toString())));

        store.purgeOrphans(t0.plus(Duration.ofDays(6)));
        assertTrue(Files.isDirectory(dir.resolve("orphaned").resolve(s.id().toString())));
        store.purgeOrphans(t0.plus(Duration.ofDays(8)));
        assertFalse(Files.exists(dir.resolve("orphaned").resolve(s.id().toString())));
    }

    @Test
    void songLimitsDefaults() {
        SongLimits l = SongLimits.fromConfig();
        assertEquals(new SongLimits(8, 60, 4194304, 7), l);
    }

    @Test
    void orphanOfUnknownSongIsNoop() {
        new SongStore(dir).orphan(UUID.randomUUID());
    }

    @Test
    void loopSamplesAt120Bpm4Bars() {
        assertEquals(384000L, song().loopSamples());
        assertEquals(4L * 4 * 60 * 48000 / 90, song().withBpm(90).loopSamples());
    }

    @Test
    void settingsLockedWhenHasTracks() {
        Song s = song();
        assertTrue(s.settingsLocked());
        assertFalse(s.withTracks(List.of()).settingsLocked());
    }

    @Test
    void songRejectsOutOfRangeSettings() {
        Song s = song();
        assertThrows(IllegalArgumentException.class, () -> s.withBpm(39));
        assertThrows(IllegalArgumentException.class, () -> s.withBpm(241));
        assertThrows(IllegalArgumentException.class, () -> s.withBars(0));
        assertThrows(IllegalArgumentException.class, () -> s.withBars(33));
        assertEquals(40, s.withBpm(40).bpm());
        assertEquals(32, s.withBars(32).bars());
    }

    @Test
    void rejectsPathTraversalIds() throws IOException {
        assertThrows(IllegalArgumentException.class, () -> SongStore.parseId("../../etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> SongStore.parseId("a/b"));
        assertThrows(IllegalArgumentException.class, () -> SongStore.parseId(""));
        UUID id = UUID.randomUUID();
        assertEquals(id, SongStore.parseId(id.toString()));

        // song.json 里的音轨 id 被篡改成路径：整首歌读不出来，而不是跟着走
        SongStore store = new SongStore(dir);
        Song s = song();
        store.save(s);
        Path file = dir.resolve(s.id().toString()).resolve("song.json");
        String json = Files.readString(file).replace(s.tracks().get(0).id().toString(), "../../evil");
        Files.writeString(file, json);
        assertTrue(store.load(s.id()).isEmpty());
    }

    @Test
    void purgeIgnoresStrayNonUuidEntries() throws IOException {
        SongStore store = new SongStore(dir);
        Files.createDirectories(dir.resolve("orphaned").resolve("not-a-uuid"));
        store.purgeOrphans(Instant.now().plus(Duration.ofDays(30)));
        assertTrue(Files.exists(dir.resolve("orphaned").resolve("not-a-uuid")));
    }

    @Test
    void creditsRoundTrip() {
        SongStore store = new SongStore(dir);
        Song s = song().withCredits(new Credits("Kessoku Band", "Seika", "demo"));
        store.save(s);
        assertEquals(Optional.of(s), store.load(s.id()));
    }

    @Test
    void oldSongJsonReadsEmptyCredits() throws Exception {
        SongStore store = new SongStore(dir);
        Song s = song();
        store.save(s);
        Path f = dir.resolve(s.id().toString()).resolve("song.json");
        var o = com.google.gson.JsonParser.parseString(Files.readString(f)).getAsJsonObject();
        assertTrue(o.has("credits"));
        o.remove("credits");   // J2 写的 song.json 没有这个字段
        Files.writeString(f, o.toString());
        Song back = new SongStore(dir).load(s.id()).orElseThrow();
        assertEquals(Credits.EMPTY, back.credits());
        assertEquals(s, back);
    }

    @Test
    void creditsSanitizedOnRead() throws Exception {
        SongStore store = new SongStore(dir);
        Song s = song();
        store.save(s);
        Path f = dir.resolve(s.id().toString()).resolve("song.json");
        var o = com.google.gson.JsonParser.parseString(Files.readString(f)).getAsJsonObject();
        var c = new com.google.gson.JsonObject();
        c.addProperty("artist", "§c" + "a".repeat(40));
        c.addProperty("producer", "p");
        c.addProperty("notes", "n");
        o.add("credits", c);
        Files.writeString(f, o.toString());
        Credits back = new SongStore(dir).load(s.id()).orElseThrow().credits();
        assertEquals("a".repeat(32), back.artist());
    }
}
