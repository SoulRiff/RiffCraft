package dev.riffcraft.jam.disc;

import dev.riffcraft.ServerConfig;
import dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin;
import dev.riffcraft.jam.disc.DiscPayloads.DiscExportChunk;
import dev.riffcraft.jam.disc.DiscServiceBurnTest.FakeHands;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.Actor;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService.PlayerView;
import dev.riffcraft.jam.song.SongStore;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 刻录机导出：服务器把唱片快照打包成 .riffsong 分块下发，每人每 tick 1 块；刻录机的灯跟着进度走。 */
class DiscServiceExportTest {
    static final String OW = "minecraft:overworld";
    static final BlockPos BURNER = new BlockPos(10, 64, 10);
    static final DeskKey KEY = new DeskKey(OW, BURNER);
    static final Actor A = new Actor(new UUID(0, 11), "Alice", false);
    static final Actor B = new Actor(new UUID(0, 12), "Bob", false);

    @TempDir Path dir;
    DiscStore store;
    DiscService svc;
    final Map<UUID, FakeHands> hands = new HashMap<>();
    final Map<UUID, PlayerView> views = new HashMap<>();
    /** 发出的包（玩家, 包）。 */
    final List<Map.Entry<UUID, CustomPacketPayload>> sent = new ArrayList<>();
    final List<String> lamps = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ServerConfig.reloadFrom(dir.resolve("cfg"));
        store = new DiscStore(dir.resolve("discs"));
        for (Actor a : List.of(A, B)) {
            hands.put(a.id(), new FakeHands(0));
            views.put(a.id(), new PlayerView(OW, new Vec3(12, 64, 12), false, true));
        }
        service(new DiscTransfers());
    }

    void service(DiscTransfers transfers) {
        SongService songs = new SongService(new SongStore(dir.resolve("songs")), () -> new SongLimits(8, 60, 4194304, 7),
                new SongService.Broadcaster() {
                    @Override public Collection<UUID> nearby(DeskKey desk) { return Set.of(); }
                    @Override public void send(UUID player, CustomPacketPayload msg) {}
                });
        svc = new DiscService(songs, store, hands::get, k -> Direction.NORTH, transfers,
                (k, active, progress) -> lamps.add(k.pos().toShortString() + " " + active + " " + progress),
                () -> SongLimits.DEFAULTS, DiscConfig::fromConfig,
                new ImportQuota(dir.resolve("quota.json"), java.time.Instant::now, java.time.ZoneId.systemDefault()));
        svc.sender((p, m) -> sent.add(Map.entry(p, m)));
    }

    DiscSnapshot snapshot(RiffSong s) throws IOException { return store.importSong(s, A.id()); }

    DiscSnapshot snapshot() throws IOException { return snapshot(RiffSongFixtures.small()); }

    /** 一首约 size 字节的歌（opus 段是假字节：存储和打包都不解码）。 */
    DiscSnapshot big(int size) throws IOException {
        TrackMeta m = RiffSongFixtures.small().tracks().get(0).meta();
        return snapshot(new RiffSong("Big", 120, 4, false, Direction.NORTH,
                List.of(new RiffSong.Track(m, new byte[size], RiffSongFixtures.timeline(0)))));
    }

    void hold(Actor a, DiscSnapshot snap, DyeColor colour) {
        hands.get(a.id()).held = MasterDisc.of(snap, 0, a.name()).withLabelColor(colour);
    }

    String export(Actor a, long now) { return svc.exportRequest(a, views.get(a.id()), BURNER, now); }

    void tick(int n) {
        for (int i = 0; i < n; i++) svc.tick(1000 + i, views::get);
    }

    List<CustomPacketPayload> sentTo(Actor a) {
        List<CustomPacketPayload> out = new ArrayList<>();
        for (var e : sent) if (e.getKey().equals(a.id())) out.add(e.getValue());
        return out;
    }

    /** 把发给 a 的 Begin + 块拼回文件，顺便检查哈希。 */
    byte[] received(Actor a) throws IOException {
        List<CustomPacketPayload> got = sentTo(a);
        DiscExportBegin begin = (DiscExportBegin) got.get(0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int index = 0;
        for (CustomPacketPayload p : got.subList(1, got.size())) {
            DiscExportChunk c = (DiscExportChunk) p;
            assertEquals(begin.transferId(), c.transferId());
            assertEquals(index++, c.index());
            out.write(c.data());
        }
        assertEquals(begin.chunkCount(), index);
        byte[] all = out.toByteArray();
        assertEquals(begin.totalBytes(), all.length);
        assertEquals(begin.sha256(), ChunkAssembler.sha256Hex(all));
        return all;
    }

    @Test
    void exportStreamsWholeFile() throws IOException {
        DiscSnapshot snap = snapshot();
        hold(A, snap, DyeColor.BLUE);
        assertNull(export(A, 0));
        tick(5);
        byte[] expected = RiffSongFile.write(store.toRiffSong(snap).withLabelColor(DyeColor.BLUE));
        assertArrayEquals(expected, received(A));
    }

    @Test
    void pacedOneChunkPerTickPerPlayer() throws IOException {
        DiscSnapshot snap = big(4_000_000);
        hold(A, snap, DyeColor.RED);
        hold(B, snap, DyeColor.RED);
        assertNull(export(A, 0));
        assertNull(export(B, 0));
        tick(1);
        List<CustomPacketPayload> a = sentTo(A);
        assertEquals(2, a.size(), "Begin + one chunk");
        assertInstanceOf(DiscExportBegin.class, a.get(0));
        assertEquals(0, ((DiscExportChunk) a.get(1)).index());
        assertEquals(2, sentTo(B).size(), "each player gets their own chunk per tick");
        tick(1);
        assertEquals(3, sentTo(A).size());
        int chunks = ((DiscExportBegin) a.get(0)).chunkCount();
        assertTrue(chunks > 130, "4 MB is many chunks: " + chunks);
        tick(chunks);
        assertEquals(RiffSongFile.write(store.toRiffSong(snap)).length, received(A).length);
    }

    @Test
    void oneExportInFlightPerPlayer() throws IOException {
        DiscSnapshot snap = big(200_000);
        hold(A, snap, DyeColor.RED);
        hold(B, snap, DyeColor.RED);
        assertNull(export(A, 0));
        assertEquals(DiscService.EXPORTING, export(A, 60_000));
        assertNull(export(B, 0), "another player is not blocked");
        tick(20);
        assertNull(export(A, 120_000), "after it finished");
        assertTrue(hands.get(A.id()).told.contains(DiscService.EXPORTING));
    }

    @Test
    void requestsAreRateLimited() throws IOException {
        DiscSnapshot snap = snapshot();
        hold(A, snap, DyeColor.RED);
        assertNull(export(A, 0));
        tick(5);
        assertEquals(DiscService.COOLDOWN, export(A, 5_000));
        assertNull(export(A, 10_000));
    }

    @Test
    void notHoldingMasterRejected() throws IOException {
        assertEquals(DiscService.NOT_HOLDING, export(A, 0));
        hands.get(A.id()).heldWithoutData = true;     // 创造模式物品栏里拿的、没有组件的母带唱片
        assertEquals(DiscService.INVALID, export(A, 0));
        tick(3);
        assertEquals(List.of(), sent);
        assertEquals(List.of(), lamps);
    }

    @Test
    void tooFarRejected() throws IOException {
        hold(A, snapshot(), DyeColor.RED);
        views.put(A.id(), new PlayerView(OW, new Vec3(10.5 + 8.6, 64.5, 10.5), false, true));
        assertEquals(DiscService.TOO_FAR, export(A, 0));
        views.put(A.id(), new PlayerView(OW, new Vec3(10.5 + 7.9, 64.5, 10.5), false, true));
        assertNull(export(A, 0));
    }

    @Test
    void missingSnapshotRejected() {
        hands.get(A.id()).held = new MasterDisc(UUID.randomUUID(), "Elsewhere", 120, 4, 1, List.of("Kai"));
        assertEquals(DiscService.MISSING, export(A, 0));
        tick(2);
        assertEquals(List.of(), sent);
    }

    @Test
    void logoutDropsQueue() throws IOException {
        DiscSnapshot snap = big(200_000);
        hold(A, snap, DyeColor.RED);
        hold(B, snap, DyeColor.RED);
        assertNull(export(A, 0));
        assertNull(export(B, 0));
        tick(1);
        svc.forget(A.id());                           // 下线
        views.put(B.id(), null);                      // B 在 tick 里发现不在线
        int before = sent.size();
        tick(5);
        assertEquals(before, sent.size(), "nothing more is sent to either");
        assertEquals("10, 64, 10 false 0", lamps.get(lamps.size() - 1));
    }

    @Test
    void burnerLampsFollowTransfer() throws IOException {
        DiscSnapshot snap = big(200_000);
        int len = RiffSongFile.write(store.toRiffSong(snap)).length;
        service(new DiscTransfers((len + 7) / 8));    // 正好 8 块
        hold(A, snap, DyeColor.RED);
        assertNull(export(A, 0));
        tick(12);
        assertEquals(List.of("10, 64, 10 true 0", "10, 64, 10 true 1", "10, 64, 10 true 2", "10, 64, 10 true 3",
                "10, 64, 10 true 4", "10, 64, 10 false 0"), lamps);
    }

    @Test
    void twoTransfersOneBurner() throws IOException {
        DiscSnapshot snap = big(200_000);
        int len = RiffSongFile.write(store.toRiffSong(snap)).length;
        service(new DiscTransfers((len + 7) / 8));
        hold(A, snap, DyeColor.RED);
        hold(B, snap, DyeColor.RED);
        assertNull(export(A, 0));
        tick(2);
        assertNull(export(B, 0));
        for (int i = 0; i < 12; i++) svc.tick(5000 + i, views::get);
        assertEquals(List.of("10, 64, 10 true 0", "10, 64, 10 true 1", "10, 64, 10 true 2", "10, 64, 10 true 3",
                "10, 64, 10 true 4", "10, 64, 10 true 3", "10, 64, 10 true 4", "10, 64, 10 false 0"), lamps);
        assertTrue(svc.activeAt(KEY) == false);
    }

    // ---------- §19 标签颜色 ----------

    static List<String> tree(Path root) throws IOException {
        List<String> out = new ArrayList<>();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : (Iterable<Path>) s.sorted()::iterator) {
                out.add(root.relativize(p) + (Files.isRegularFile(p) ? " " + ChunkAssembler.sha256Hex(Files.readAllBytes(p)) : ""));
            }
        }
        return out;
    }

    @Test
    void labelColorChangesItemOnly() throws IOException {
        DiscSnapshot snap = snapshot();
        hold(A, snap, DyeColor.RED);
        List<String> before = tree(dir.resolve("discs"));
        assertNull(svc.labelColor(A, true, DyeColor.LIME.getId()));
        assertEquals(DyeColor.LIME, hands.get(A.id()).held.labelColor());
        assertEquals(snap.discId(), hands.get(A.id()).held.discId());
        assertEquals(before, tree(dir.resolve("discs")), "the snapshot is untouched");
    }

    @Test
    void labelColorRejectsUnknown() throws IOException {
        hold(A, snapshot(), DyeColor.RED);
        assertEquals(DiscService.UNKNOWN_COLOR, svc.labelColor(A, true, -1));
        assertEquals(DiscService.UNKNOWN_COLOR, svc.labelColor(A, true, 16));
        assertEquals(DyeColor.RED, hands.get(A.id()).held.labelColor());
        hands.get(B.id()).heldWithoutData = true;
        assertEquals(DiscService.INVALID, svc.labelColor(B, true, 3));
        hands.get(B.id()).heldWithoutData = false;
        assertEquals(DiscService.NOT_HOLDING, svc.labelColor(B, true, 3));
    }

    @Test
    void exportCarriesCreditsAndColor() throws IOException {
        RiffSong s = RiffSongFixtures.small();
        Credits c = new Credits("The Band", "Kai", "first take");
        DiscSnapshot snap = snapshot(new RiffSong("Credits", s.bpm(), s.bars(), s.metronome(), Direction.EAST, s.tracks(),
                c, DyeColor.RED));
        hold(A, snap, DyeColor.PURPLE);
        assertNull(export(A, 0));
        tick(3);
        RiffSong back = RiffSongFile.read(received(A));
        assertEquals(c, back.credits());
        assertEquals(DyeColor.PURPLE, back.labelColor());
        assertEquals(Direction.EAST, back.deskFacing());
    }

    @Test
    void labelColorNeedsBurnerNearby() throws IOException {
        hold(A, snapshot(), DyeColor.RED);
        assertEquals(DiscService.TOO_FAR, svc.labelColor(A, false, DyeColor.LIME.getId()));
        assertEquals(DyeColor.RED, hands.get(A.id()).held.labelColor());
        assertNull(svc.labelColor(A, true, DyeColor.LIME.getId()));
    }

    @Test
    void burnerRangeSharedWithExport() {
        assertTrue(DiscService.inRange(new Vec3(10.5 + 7.9, 64.5, 10.5), BURNER));
        assertFalse(DiscService.inRange(new Vec3(10.5 + 8.6, 64.5, 10.5), BURNER));
    }

    @Test
    void enqueueOverflowReturnsError() throws IOException {
        service(new DiscTransfers() {
            @Override public int enqueue(UUID player, UUID id, byte[] data) { throw new IllegalArgumentException("size"); }
        });
        hold(A, snapshot(), DyeColor.RED);
        assertEquals(DiscService.TOO_LARGE, export(A, 0));
        assertFalse(svc.activeAt(KEY));
    }
}
