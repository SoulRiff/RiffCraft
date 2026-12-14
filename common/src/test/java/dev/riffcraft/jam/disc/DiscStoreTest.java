package dev.riffcraft.jam.disc;

import dev.riffcraft.ServerConfig;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongStore;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class DiscStoreTest {
    @TempDir Path dir;
    Path discs, desks;
    SongStore deskStore;
    final UUID owner = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        ServerConfig.reloadFrom(dir.resolve("cfg"));
        discs = dir.resolve("discs");
        desks = dir.resolve("desks");
        deskStore = new SongStore(desks);
    }

    /** 在录音台库里建一首两轨的歌，音轨字节和 sha256 一致。 */
    Song deskSong() {
        UUID leader = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        List<TrackMeta> metas = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            byte[] opus = RiffSongFixtures.opus(2 + i), tl = RiffSongFixtures.timeline(i);
            byte[] all = new byte[opus.length + tl.length];
            System.arraycopy(opus, 0, all, 0, opus.length);
            System.arraycopy(tl, 0, all, opus.length, tl.length);
            UUID tid = UUID.randomUUID();
            metas.add(new TrackMeta(tid, UUID.randomUUID(), "Kai" + i, ChunkAssembler.sha256Hex(all), all.length,
                    1920, 0.8f, false, i == 1, new Vec3(1.5 + i, 0, -2), 90f, "riffcraft:test_guitar", 0xFF8800, 3,
                    true, RiffSongFixtures.png(64, 32, 64), "tex", i == 1));
            deskStore.writeTrack(id, tid, opus);
            deskStore.writeTimeline(id, tid, tl);
        }
        Song s = new Song(id, "Nocturne", 100, 4, true, leader, Set.of(leader, UUID.randomUUID()), metas, 5555L);
        deskStore.save(s);
        return s;
    }

    @Test
    void burnCopiesTracksAndJson() throws IOException {
        DiscStore store = new DiscStore(discs);
        Song desk = deskSong();
        DiscSnapshot d = store.burn(desk, Direction.EAST, deskStore, owner);

        assertNotEquals(desk.id(), d.discId());
        assertEquals(d.discId(), d.song().id());
        assertEquals(-1L, d.song().startedAtServerMs());
        assertTrue(d.song().members().isEmpty());
        assertEquals(owner, d.song().leader());
        assertEquals(desk.tracks(), d.song().tracks());
        assertEquals(d, store.load(d.discId()).orElseThrow());
        for (TrackMeta t : desk.tracks()) {
            assertArrayEquals(deskStore.readTrack(desk.id(), t.id()), store.tracks().readTrack(d.discId(), t.id()));
            assertArrayEquals(deskStore.readTimeline(desk.id(), t.id()), store.tracks().readTimeline(d.discId(), t.id()));
        }
        assertFalse(Files.exists(discs.resolve(".staging")));
    }

    @Test
    void laterDeskEditsDoNotAffectSnapshot() throws IOException {
        DiscStore store = new DiscStore(discs);
        Song desk = deskSong();
        DiscSnapshot d = store.burn(desk, Direction.NORTH, deskStore, owner);
        RiffSong before = store.toRiffSong(d);

        TrackMeta first = desk.tracks().get(0);
        deskStore.deleteTrack(desk.id(), first.id());
        deskStore.save(desk.withName("renamed").withTracks(List.of()));
        deskStore.orphan(desk.id());

        DiscSnapshot again = store.load(d.discId()).orElseThrow();
        assertEquals(d, again);
        assertEquals("Nocturne", again.song().name());
        assertEquals(before, store.toRiffSong(again));
    }

    @Test
    void crashBeforeMoveLeavesNoSnapshot() throws IOException {
        SongStore.Mover crash = (from, to) -> {
            if (Files.isDirectory(from)) throw new IOException("crash before move");
            SongStore.ATOMIC_MOVE.move(from, to);
        };
        DiscStore store = new DiscStore(discs, crash);
        assertThrows(IOException.class, () -> store.burn(deskSong(), Direction.NORTH, deskStore, owner));
        try (Stream<Path> s = Files.list(discs)) {
            assertEquals(List.of(), s.toList());   // 没有 <discId>，.staging 也被清掉
        }
    }

    @Test
    void corruptDeskTrackRefusesBurn() throws IOException {
        DiscStore store = new DiscStore(discs);
        Song desk = deskSong();
        TrackMeta t = desk.tracks().get(1);
        byte[] bad = deskStore.readTrack(desk.id(), t.id());
        bad[bad.length - 1] ^= 1;
        deskStore.writeTrack(desk.id(), t.id(), bad);
        assertThrows(IOException.class, () -> store.burn(desk, Direction.NORTH, deskStore, owner));
        assertNoDiscDirs();
    }

    @Test
    void missingDeskTrackRefusesBurn() {
        DiscStore store = new DiscStore(discs);
        Song desk = deskSong();
        deskStore.deleteTrack(desk.id(), desk.tracks().get(0).id());
        assertThrows(IOException.class, () -> store.burn(desk, Direction.NORTH, deskStore, owner));
        assertNoDiscDirs();
    }

    @Test
    void importAssignsFreshIdsNeverFileNames() throws IOException {
        DiscStore store = new DiscStore(discs);
        RiffSong s = RiffSongFixtures.small();
        RiffSong evil = new RiffSong("../../evil", s.bpm(), s.bars(), s.metronome(), s.deskFacing(), s.tracks());
        DiscSnapshot d = store.importSong(evil, owner);

        try (Stream<Path> files = Files.list(discs)) {
            List<Path> l = files.toList();
            assertEquals(1, l.size());
            assertEquals(d.discId().toString(), l.get(0).getFileName().toString());
        }
        assertEquals("../../evil", d.song().name());
        assertEquals(owner, d.song().leader());
        assertFalse(Files.exists(dir.resolve("evil")));
        assertEquals(d, store.load(d.discId()).orElseThrow());
        for (int i = 0; i < 2; i++) {
            assertNotEquals(s.tracks().get(i).meta().id(), d.song().tracks().get(i).id());
        }
    }

    @Test
    void toRiffSongRoundTrips() throws IOException {
        DiscStore store = new DiscStore(discs);
        Song desk = deskSong();
        DiscSnapshot d = store.burn(desk, Direction.WEST, deskStore, owner);
        RiffSong out = store.toRiffSong(d);
        RiffSong back = RiffSongFile.read(RiffSongFile.write(out));
        DiscSnapshot d2 = store.importSong(back, UUID.randomUUID());

        assertEquals(d.song().name(), d2.song().name());
        assertEquals(d.song().bpm(), d2.song().bpm());
        assertEquals(Direction.WEST, d2.deskFacing());
        RiffSong again = store.toRiffSong(d2);
        assertEquals(2, again.tracks().size());
        for (int i = 0; i < 2; i++) {
            TrackMeta a = out.tracks().get(i).meta(), b = again.tracks().get(i).meta();
            assertEquals(a.offset(), b.offset());
            assertEquals(a.recorderName(), b.recorderName());
            assertEquals(a.volume(), b.volume());
            assertEquals(a.slimArms(), b.slimArms());
            assertArrayEquals(a.skinPng(), b.skinPng());
            assertArrayEquals(out.tracks().get(i).opus(), again.tracks().get(i).opus());
            assertArrayEquals(out.tracks().get(i).timeline(), again.tracks().get(i).timeline());
        }
    }

    @Test
    void snapshotIsNeverModifiedByLoad() throws Exception {
        DiscStore store = new DiscStore(discs);
        DiscSnapshot d = store.burn(deskSong(), Direction.SOUTH, deskStore, owner);
        List<String> before = hashes(discs.resolve(d.discId().toString()));
        store.load(d.discId());
        store.load(d.discId());
        store.toRiffSong(d);
        assertEquals(before, hashes(discs.resolve(d.discId().toString())));
        assertFalse(before.isEmpty());
    }

    @Test
    void staleStagingCleanedOnStart() throws IOException {
        Path stale = discs.resolve(".staging").resolve(UUID.randomUUID().toString());
        Files.createDirectories(stale);
        Files.writeString(stale.resolve("song.json"), "{");
        new DiscStore(discs);
        assertFalse(Files.exists(discs.resolve(".staging")));
    }

    @Test
    void facingSurvivesReload() throws IOException {
        DiscSnapshot d = new DiscStore(discs).burn(deskSong(), Direction.WEST, deskStore, owner);
        assertEquals(Direction.WEST, new DiscStore(discs).load(d.discId()).orElseThrow().deskFacing());
    }

    @Test
    void loadMissingIsEmptyAndCorruptThrows() throws IOException {
        DiscStore store = new DiscStore(discs);
        assertEquals(Optional.empty(), store.load(UUID.randomUUID()));
        DiscSnapshot d = store.burn(deskSong(), Direction.NORTH, deskStore, owner);
        Files.writeString(discs.resolve(d.discId().toString()).resolve("disc.json"), "{\"version\":1,\"deskFacing\":\"up\"}");
        assertThrows(IOException.class, () -> store.load(d.discId()));
        Files.delete(discs.resolve(d.discId().toString()).resolve("song.json"));
        assertThrows(IOException.class, () -> store.load(d.discId()));
    }

    @Test
    void deleteRemovesDisc() throws IOException {
        DiscStore store = new DiscStore(discs);
        DiscSnapshot d = store.burn(deskSong(), Direction.NORTH, deskStore, owner);
        store.delete(d.discId());
        assertEquals(Optional.empty(), store.load(d.discId()));
        store.delete(d.discId());   // 不存在不算错
    }

    @Test
    void snapshotRecordRejectsBadState() {
        Song s = Song.create(UUID.randomUUID(), owner);
        assertThrows(IllegalArgumentException.class, () -> new DiscSnapshot(UUID.randomUUID(), s, Direction.NORTH));
        assertThrows(IllegalArgumentException.class, () -> new DiscSnapshot(s.id(), s, Direction.NORTH));   // members 非空
        assertThrows(IllegalArgumentException.class,
                () -> new DiscSnapshot(s.id(), s.withMembers(Set.of()), Direction.UP));
        assertThrows(IllegalArgumentException.class,
                () -> new DiscSnapshot(s.id(), s.withMembers(Set.of()).withStartedAt(5), Direction.NORTH));
    }

    private void assertNoDiscDirs() {
        try (Stream<Path> s = Files.exists(discs) ? Files.list(discs) : Stream.<Path>empty()) {
            assertEquals(List.of(), s.toList());
        } catch (IOException e) {
            fail(e);
        }
    }

    private static List<String> hashes(Path root) throws Exception {
        List<String> out = new ArrayList<>();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : (Iterable<Path>) s.sorted()::iterator) {
                if (Files.isRegularFile(p)) {
                    out.add(root.relativize(p) + ":" + HexFormat.of().formatHex(
                            MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))));
                }
            }
        }
        return out;
    }

    @Test
    void creditsFlowThroughBurnImportExport() throws IOException {
        DiscStore store = new DiscStore(discs);
        Credits c = new Credits("Kessoku Band", "Seika", "demo");
        Song desk = deskSong().withCredits(c);
        deskStore.save(desk);
        DiscSnapshot burned = store.burn(desk, Direction.EAST, deskStore, owner);
        assertEquals(c, burned.song().credits());
        assertEquals(c, store.load(burned.discId()).orElseThrow().song().credits());
        RiffSong exported = store.toRiffSong(burned);
        assertEquals(c, exported.credits());
        DiscSnapshot imported = store.importSong(RiffSongFile.read(RiffSongFile.write(exported)), owner);
        assertEquals(c, imported.song().credits());
    }
}
