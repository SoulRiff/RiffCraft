package dev.riffcraft.jam.song;

import dev.riffcraft.api.SongSource;
import dev.riffcraft.jam.disc.DiscSnapshot;
import dev.riffcraft.jam.disc.DiscStore;
import dev.riffcraft.jam.disc.RiffSongFixtures;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.SongCommand;
import dev.riffcraft.jam.song.SongService.Actor;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService.PlayerView;
import dev.riffcraft.jam.song.SongService.Registration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 唱机作为第二种歌的来源：只读快照、朝向差、取出、红石、灯、下发音轨。 */
class SongServiceSourceTest {
    static final String OW = "minecraft:overworld";
    static final DeskKey P1 = new DeskKey(OW, new BlockPos(0, 64, 0));
    static final DeskKey P2 = new DeskKey(OW, new BlockPos(20, 64, 0));
    static final Actor VIEWER = new Actor(new UUID(0, 7), "Viewer", true);
    static final Actor FAR_VIEWER = new Actor(new UUID(0, 8), "Far", false);

    @TempDir Path dir;
    final SongLimits limits = new SongLimits(8, 60, 4194304, 7);
    final List<CustomPacketPayload> sent = new ArrayList<>();
    final Set<UUID> nearby = new HashSet<>();
    SongService svc;
    DiscStore discs;
    DiscSnapshot snap;

    final SongService.Broadcaster capture = new SongService.Broadcaster() {
        @Override public Collection<UUID> nearby(DeskKey desk) { return Set.copyOf(nearby); }
        @Override public void send(UUID player, CustomPacketPayload msg) { sent.add(msg); }
    };

    @BeforeEach
    void setUp() throws IOException {
        svc = new SongService(new SongStore(dir.resolve("songs")), () -> limits, capture);
        discs = new DiscStore(dir.resolve("discs"));
        svc.discs(discs);
        snap = discs.importSong(RiffSongFixtures.small(), new UUID(0, 1));
        nearby.add(VIEWER.id());
    }

    static PlayerView view(Vec3 pos) { return new PlayerView(OW, pos, true, true); }

    Registration insert(DeskKey key, boolean playing, long now) {
        return svc.registerPlayer(key, snap.discId(), Direction.EAST, playing, now);
    }

    /** 快照目录里全部文件（名字 + 内容）的哈希。 */
    String snapshotHash() throws IOException {
        Path d = dir.resolve("discs").resolve(snap.discId().toString());
        StringBuilder b = new StringBuilder();
        try (Stream<Path> s = Files.walk(d)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                b.append(d.relativize(p)).append('=').append(ChunkAssembler.sha256Hex(Files.readAllBytes(p))).append(';');
            }
        }
        return b.toString();
    }

    boolean phantomSongDir() { return Files.exists(dir.resolve("songs").resolve(snap.discId().toString())); }

    @Test
    void insertStartsAfterLead() {
        assertEquals(Registration.OK, insert(P1, true, 1000));
        assertEquals(1000 + SongService.COUNT_IN_LEAD_MS, svc.songAt(P1).orElseThrow().startedAtServerMs());
        assertEquals(1400, svc.songAt(P1).orElseThrow().startedAtServerMs());
        assertEquals(SongSource.PLAYER, svc.sourceAt(P1).orElseThrow());
        assertEquals(1, svc.playingSongs().size());
        assertEquals(Registration.OK, insert(P2, false, 1000));
        assertEquals(-1, svc.songAt(P2).orElseThrow().startedAtServerMs(), "not playing: stopped");
    }

    @Test
    void ejectStopsAndSendsRemoved() throws IOException {
        String before = snapshotHash();
        assertEquals(Registration.OK, insert(P1, true, 1000));
        sent.clear();
        svc.ejectPlayer(P1);
        assertTrue(sent.contains(new SongPayloads.SongRemoved(P1.pos())), "nearby told it is gone");
        assertTrue(svc.sourceAt(P1).isEmpty());
        assertTrue(svc.songAt(P1).isEmpty());
        assertTrue(svc.playingSongs().isEmpty());
        assertEquals(before, snapshotHash(), "snapshot untouched");
        assertFalse(phantomSongDir());
    }

    @Test
    void playerRejectsEveryCommand() {
        assertEquals(Registration.OK, insert(P1, true, 1000));
        long now = 10_000;
        for (Op op : Op.values()) {
            now += 1000;   // 避开每秒 10 条的限速
            SongCommand c = new SongCommand(P1.pos(), op, VIEWER.id(), 120, 4, 0.5f, true, "x");
            assertEquals("read-only", svc.command(VIEWER, view(new Vec3(2, 64, 2)), c, now), op.name());
        }
        assertEquals(1400, svc.songAt(P1).orElseThrow().startedAtServerMs(), "nothing changed");
    }

    @Test
    void redstoneEdgesOnPlayer() throws IOException {
        String before = snapshotHash();
        assertEquals(Registration.OK, insert(P1, false, 1000));
        assertTrue(svc.redstone(P1, true, 5000));
        assertEquals(5000, svc.songAt(P1).orElseThrow().startedAtServerMs());
        assertTrue(svc.redstone(P1, true, 6000));
        assertEquals(5000, svc.songAt(P1).orElseThrow().startedAtServerMs(), "already playing: unchanged");
        assertTrue(svc.redstone(P1, false, 7000));
        assertEquals(-1, svc.songAt(P1).orElseThrow().startedAtServerMs());
        assertEquals(before, snapshotHash());
        assertFalse(phantomSongDir());
    }

    @Test
    void snapshotUnchangedAfterRedstoneAndPlayStop() throws IOException {
        String before = snapshotHash();
        assertEquals(Registration.OK, insert(P1, true, 1000));
        svc.redstone(P1, false, 2000);
        svc.redstone(P1, true, 3000);
        assertEquals("read-only", svc.command(VIEWER, view(new Vec3(1, 64, 1)), SongCommand.of(P1.pos(), Op.STOP), 4000));
        assertEquals("read-only", svc.command(VIEWER, view(new Vec3(1, 64, 1)), SongCommand.of(P1.pos(), Op.PLAY), 5000));
        svc.ejectPlayer(P1);
        assertEquals(Registration.OK, insert(P1, false, 6000));
        svc.redstone(P1, true, 7000);
        svc.redstone(P1, false, 8000);
        svc.unregister(P1, snap.discId());
        assertEquals(before, snapshotHash(), "snapshot file hashes unchanged");
        assertFalse(phantomSongDir(), "no phantom songs/<discId>");
        assertEquals(-1, discs.load(snap.discId()).orElseThrow().song().startedAtServerMs());
    }

    @Test
    void discTracksAreReadOnly() {
        SongStore ro = discs.tracks();
        Song s = snap.song();
        UUID t = s.tracks().get(0).id();
        assertThrows(UnsupportedOperationException.class, () -> ro.save(s.withStartedAt(5)));
        assertThrows(UnsupportedOperationException.class, () -> ro.writeTrack(s.id(), t, new byte[1]));
        assertThrows(UnsupportedOperationException.class, () -> ro.writeTimeline(s.id(), t, new byte[1]));
        assertThrows(UnsupportedOperationException.class, () -> ro.deleteTrack(s.id(), t));
        assertThrows(UnsupportedOperationException.class, () -> ro.orphan(s.id()));
        assertNotNull(ro.readTrack(s.id(), t), "reads still work");
    }

    @Test
    void lampsForPlayerSource() {
        List<String> lamps = new ArrayList<>();
        svc.lamps((key, playing, rec) -> lamps.add(key.pos().getX() + ":" + playing + "/" + rec));
        assertEquals(Registration.OK, insert(P1, true, 1000));
        assertEquals(List.of("0:true/OFF"), lamps);
        lamps.clear();
        svc.ejectPlayer(P1);
        assertEquals(List.of("0:false/OFF"), lamps);
    }

    @Test
    void duplicatedDiscPlaysInTwoPlayersIndependently() throws IOException {
        String before = snapshotHash();
        assertEquals(Registration.OK, insert(P1, true, 1000));
        assertEquals(Registration.OK, insert(P2, true, 2000));
        svc.ejectPlayer(P1);
        assertEquals(SongSource.PLAYER, svc.sourceAt(P2).orElseThrow());
        assertEquals(2400, svc.songAt(P2).orElseThrow().startedAtServerMs());
        assertEquals(1, svc.playingSongs().size());
        sent.clear();
        TrackMeta t = snap.song().tracks().get(0);
        assertNull(svc.trackRequest(VIEWER, view(new Vec3(21, 64, 1)), new SongPayloads.TrackRequest(snap.discId(), t.id()), 3000));
        assertInstanceOf(SongPayloads.TrackDataBegin.class, sent.get(0));
        assertEquals(before, snapshotHash());
    }

    @Test
    void trackRequestServedFromDiscStore() {
        assertEquals(Registration.OK, insert(P1, true, 1000));
        sent.clear();
        TrackMeta t = snap.song().tracks().get(0);
        assertNull(svc.trackRequest(VIEWER, view(new Vec3(3, 64, 3)), new SongPayloads.TrackRequest(snap.discId(), t.id()), 2000));
        var b = (SongPayloads.TrackDataBegin) sent.get(0);
        assertEquals(t.sha256(), b.sha256());
        assertEquals(t.bytes(), b.totalBytes());
        assertEquals(1 + b.chunkCount(), sent.size());
        // 唱机 64 格外不下发
        assertEquals("too far", svc.trackRequest(FAR_VIEWER, view(new Vec3(0, 64, 100)),
                new SongPayloads.TrackRequest(snap.discId(), t.id()), 2000));
    }

    @Test
    void missingSnapshotIsAbsent() throws IOException {
        assertEquals(Registration.ABSENT, svc.registerPlayer(P1, UUID.randomUUID(), Direction.EAST, true, 0));
        assertTrue(svc.sourceAt(P1).isEmpty());
        UUID broken = UUID.randomUUID();
        Files.createDirectories(dir.resolve("discs").resolve(broken.toString()));
        Files.writeString(dir.resolve("discs").resolve(broken.toString()).resolve("song.json"), "{not json");
        assertEquals(Registration.RETRY, svc.registerPlayer(P1, broken, Direction.EAST, true, 0));
        assertTrue(svc.sourceAt(P1).isEmpty());
    }

    @Test
    void playerStateCarriesKindDeltaAndMaxLimits() {
        sent.clear();
        assertEquals(Registration.OK, insert(P1, true, 1000));   // 快照录音台朝北，唱机朝东
        SongPayloads.SongState st = null;
        for (CustomPacketPayload m : sent) if (m instanceof SongPayloads.SongState s) st = s;
        assertNotNull(st);
        assertEquals(SongSource.PLAYER, st.source());
        assertEquals(90, st.yawDelta());
        assertEquals(limits.maxTracks(), st.maxTracks());
        assertEquals(limits.maxTrackSeconds(), st.maxTrackSeconds());
        assertEquals(limits.maxBytesPerSong(), st.maxBytesPerSong());
        assertEquals(snap.discId(), st.song().id());
        assertEquals(SongPayloads.RecPhase.IDLE, st.phase());
    }

    @Test
    void reinsertAtSameKeyReplacesSource() {
        assertEquals(Registration.OK, insert(P1, true, 1000));
        assertEquals(Registration.OK, svc.registerPlayer(P1, snap.discId(), Direction.SOUTH, false, 2000));
        assertEquals(-1, svc.songAt(P1).orElseThrow().startedAtServerMs());
        assertTrue(svc.playingSongs().isEmpty());
    }

    @Test
    void deskSourceKindIsDesk() {
        svc.create(new DeskKey(OW, new BlockPos(40, 64, 0)), VIEWER.id());
        assertEquals(SongSource.DESK, svc.sourceAt(new DeskKey(OW, new BlockPos(40, 64, 0))).orElseThrow());
    }
}
