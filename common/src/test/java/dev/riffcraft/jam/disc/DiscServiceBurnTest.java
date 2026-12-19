package dev.riffcraft.jam.disc;

import dev.riffcraft.ServerConfig;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.SongCommand;
import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.SongService.Actor;
import dev.riffcraft.jam.song.SongService.DeskKey;
import dev.riffcraft.jam.song.SongService.PlayerView;
import dev.riffcraft.jam.song.SongService.RecordingPhase;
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

/** 在录音台刻录母带唱片：权限、前置条件、"扣了卡就一定给了唱片，没给唱片就不扣卡，不留孤儿快照"。 */
class DiscServiceBurnTest {
    static final String OW = "minecraft:overworld";
    static final DeskKey DESK = new DeskKey(OW, new BlockPos(0, 64, 0));
    static final Vec3 NEAR = new Vec3(3, 64, 3);
    static final Actor LEADER = new Actor(new UUID(0, 1), "Leader", false);
    static final Actor MEMBER = new Actor(new UUID(0, 2), "Member", false);
    static final Actor OUTSIDER = new Actor(new UUID(0, 3), "Outsider", false);
    static final long CLOCK = 1_765_000_000_000L;

    @TempDir Path dir;
    SongStore songs;
    SongService svc;
    final Map<UUID, PlayerView> views = new HashMap<>();
    final Map<UUID, FakeHands> hands = new HashMap<>();
    Direction facing = Direction.NORTH;

    /** 假背包：空白唱片数、扣卡能不能成功、收到的唱片和提示。 */
    static final class FakeHands implements DiscHands {
        int blanks;
        boolean consumeWorks = true;
        boolean creative;
        final List<MasterDisc> given = new ArrayList<>();
        final List<String> told = new ArrayList<>();

        FakeHands(int blanks) { this.blanks = blanks; }

        @Override public int blankCount() { return blanks; }

        @Override public boolean consumeBlank() {
            if (!consumeWorks || blanks <= 0) return false;
            blanks--;
            return true;
        }

        @Override public void giveMaster(MasterDisc d) { given.add(d); }

        /** 主手拿着的母带唱片（null = 没拿）；heldWithoutData = 拿着一张没有数据组件的母带唱片（创造模式物品栏里拿的）。 */
        MasterDisc held;
        boolean heldWithoutData;

        @Override public MasterDisc heldMaster() { return held; }

        @Override public boolean holdingMasterItem() { return held != null || heldWithoutData; }

        @Override public boolean replaceHeldMaster(MasterDisc d) {
            if (held == null) return false;
            held = d;
            return true;
        }

        @Override public boolean creative() { return creative; }

        @Override public void tell(String key, Object... args) { told.add(key); }
    }

    final List<CustomPacketPayload> sent = new ArrayList<>();
    final SongService.Broadcaster quiet = new SongService.Broadcaster() {
        @Override public Collection<UUID> nearby(DeskKey desk) { return Set.of(OUTSIDER.id()); }
        @Override public void send(UUID player, CustomPacketPayload msg) { sent.add(msg); }
    };

    @BeforeEach
    void setUp() {
        ServerConfig.reloadFrom(dir.resolve("cfg"));
        songs = new SongStore(dir.resolve("songs"));
        svc = new SongService(songs, () -> new SongLimits(8, 60, 4194304, 7), quiet);
        for (Actor a : List.of(LEADER, MEMBER, OUTSIDER)) {
            views.put(a.id(), new PlayerView(OW, NEAR, true, true));
            hands.put(a.id(), new FakeHands(3));
        }
    }

    /** 刻录出口被调用的次数（冷却中的拒绝必须在任何 I/O 之前，出口不该被调到）。 */
    int hookCalls;

    DiscService service(DiscStore store) {
        DiscService d = new DiscService(svc, store, hands::get, key -> facing, new DiscTransfers(), (k, a, p) -> {},
                () -> SongLimits.DEFAULTS, DiscConfig::fromConfig,
                new ImportQuota(dir.resolve("quota.json"), java.time.Instant::now, java.time.ZoneId.systemDefault()));
        d.wallClock(() -> CLOCK);
        svc.burnHook((a, k, s) -> {
            hookCalls++;
            return d.burn(a, k, s);
        });
        return d;
    }

    DiscStore discs() { return new DiscStore(dir.resolve("discs")); }

    /** 在录音台库里建一首两轨（或零轨）的歌并登记到录音台。 */
    Song deskSong(int trackCount, Credits credits) {
        UUID id = UUID.randomUUID();
        List<TrackMeta> metas = new ArrayList<>();
        for (int i = 0; i < trackCount; i++) {
            byte[] opus = RiffSongFixtures.opus(2 + i), tl = RiffSongFixtures.timeline(i);
            byte[] all = new byte[opus.length + tl.length];
            System.arraycopy(opus, 0, all, 0, opus.length);
            System.arraycopy(tl, 0, all, opus.length, tl.length);
            UUID tid = UUID.randomUUID();
            UUID rec = i == 0 ? MEMBER.id() : LEADER.id();
            metas.add(new TrackMeta(tid, rec, i == 0 ? "Member" : "Leader", ChunkAssembler.sha256Hex(all), all.length,
                    1920, 0.8f, false, false, new Vec3(1.5 + i, 0, -2), 90f, "riffcraft:test_guitar", 0xFF8800, 3,
                    true, RiffSongFixtures.png(64, 32, 64), "", false));
            songs.writeTrack(id, tid, opus);
            songs.writeTimeline(id, tid, tl);
        }
        Song s = new Song(id, "Nocturne", 120, 4, true, LEADER.id(), Set.of(LEADER.id(), MEMBER.id()), metas, -1L, credits);
        songs.save(s);
        assertTrue(svc.register(DESK, id, 0).ok());
        return s;
    }

    Song deskSong(int trackCount) { return deskSong(trackCount, Credits.EMPTY); }

    String burn(Actor a, long now) {
        return svc.command(a, views.get(a.id()), SongCommand.of(DESK.pos(), Op.BURN), now);
    }

    List<Path> discDirs() throws IOException {
        Path root = dir.resolve("discs");
        if (!Files.isDirectory(root)) return List.of();
        try (Stream<Path> s = Files.list(root)) { return s.toList(); }
    }

    // ---------- 权限 ----------

    @Test
    void memberCanBurn() {
        service(discs());
        deskSong(2);
        assertNull(burn(MEMBER, 1000));
        assertEquals(1, hands.get(MEMBER.id()).given.size());
    }

    @Test
    void leaderCanBurn() {
        service(discs());
        deskSong(2);
        assertNull(burn(LEADER, 1000));
        assertEquals(1, hands.get(LEADER.id()).given.size());
    }

    @Test
    void outsiderCannotBurn() throws IOException {
        service(discs());
        deskSong(2);
        assertEquals("denied", burn(OUTSIDER, 1000));
        assertEquals(3, hands.get(OUTSIDER.id()).blanks);
        assertTrue(hands.get(OUTSIDER.id()).given.isEmpty());
        assertEquals(List.of(), discDirs());
    }

    // ---------- 前置条件 ----------

    @Test
    void noTracksRejected() throws IOException {
        DiscService d = service(discs());
        Song s = deskSong(0);
        assertEquals(DiscService.NOTHING_TO_BURN, burn(LEADER, 1000));
        // 绕过 command 直接调也一样拦住（DiscStore.burn 本身接受零轨）
        assertEquals(DiscService.NOTHING_TO_BURN, d.burn(LEADER, DESK, s));
        assertEquals(3, hands.get(LEADER.id()).blanks);
        assertEquals(List.of(), discDirs());
    }

    @Test
    void rejectedDuringCountInRecordingAndUploading() throws IOException {
        service(discs());
        deskSong(1);
        svc.links().link(MEMBER.id(), DESK);   // 开录需要接入 + 预留位
        assertNull(svc.links().reserve(MEMBER.id(), DESK, 0, 8));
        assertNull(svc.command(MEMBER, views.get(MEMBER.id()), SongCommand.of(DESK.pos(), Op.RECORD), 1000));
        assertEquals(RecordingPhase.COUNT_IN, svc.phase(DESK));
        assertEquals(DiscService.BUSY, burn(LEADER, 1001));

        long now = advanceUntil(RecordingPhase.RECORDING, 1001);
        assertEquals(DiscService.BUSY, burn(LEADER, now + 1));

        now = advanceUntil(RecordingPhase.UPLOADING, now + 1);
        assertEquals(DiscService.BUSY, burn(LEADER, now + 1));

        assertEquals(3, hands.get(LEADER.id()).blanks);
        assertTrue(hands.get(LEADER.id()).given.isEmpty());
        assertEquals(List.of(), discDirs());
    }

    long advanceUntil(RecordingPhase phase, long from) {
        for (long t = from; t < from + 60_000; t += 50) {
            svc.tick(t, views::get);
            svc.links().link(MEMBER.id(), DESK);   // 客户端的心跳
            if (svc.phase(DESK) == phase) return t;
        }
        fail("never reached " + phase);
        return -1;
    }

    // ---------- 成功 ----------

    @Test
    void consumesOneBlankGivesOneMaster() throws IOException {
        DiscStore store = discs();
        service(store);
        Song s = deskSong(2);
        assertNull(burn(MEMBER, 1000));
        FakeHands h = hands.get(MEMBER.id());
        assertEquals(2, h.blanks);
        assertEquals(1, h.given.size());
        assertEquals(List.of(DiscService.BURNED), h.told);
        MasterDisc m = h.given.get(0);
        assertEquals("Nocturne", m.name());
        assertEquals(s.bpm(), m.bpm());
        assertEquals(s.bars(), m.bars());
        assertEquals(2, m.trackCount());
        assertEquals(List.of("Member", "Leader"), m.recorders());
        DiscSnapshot snap = store.load(m.discId()).orElseThrow();
        assertEquals(s.tracks(), snap.song().tracks());
        assertEquals(MEMBER.id(), snap.song().leader(), "burner owns the snapshot");
        assertEquals(1, discDirs().size());
    }

    @Test
    void snapshotCarriesDeskFacing() throws IOException {
        DiscStore store = discs();
        service(store);
        facing = Direction.EAST;
        deskSong(1);
        assertNull(burn(LEADER, 1000));
        MasterDisc m = hands.get(LEADER.id()).given.get(0);
        assertEquals(Direction.EAST, store.load(m.discId()).orElseThrow().deskFacing());
    }

    @Test
    void burnedDiscUnaffectedByClear() throws IOException {
        DiscStore store = discs();
        service(store);
        Song s = deskSong(2);
        assertNull(burn(LEADER, 1000));
        MasterDisc m = hands.get(LEADER.id()).given.get(0);
        assertNull(svc.command(LEADER, views.get(LEADER.id()), SongCommand.of(DESK.pos(), Op.CLEAR), 2000));
        assertTrue(svc.songAt(DESK).orElseThrow().tracks().isEmpty());

        DiscSnapshot snap = store.load(m.discId()).orElseThrow();
        assertEquals(2, snap.song().tracks().size());
        RiffSong rs = store.toRiffSong(snap);   // 每条音轨都还在且 sha256 对得上
        assertEquals(s.tracks().size(), rs.tracks().size());
    }

    @Test
    void burnCopiesCredits() throws IOException {
        DiscStore store = discs();
        service(store);
        Credits c = new Credits("SoulRiff", "Kai", "first take");
        deskSong(2, c);
        assertNull(burn(MEMBER, 1000));
        MasterDisc m = hands.get(MEMBER.id()).given.get(0);
        assertEquals(c, m.credits());
        assertEquals(c, store.load(m.discId()).orElseThrow().song().credits());
        assertEquals(CLOCK, m.burnedAtMs());
        assertEquals("Member", m.burnedBy());
        assertEquals(DyeColor.RED, m.labelColor());
        assertEquals(LabelColors.DEFAULT, m.labelColor());
    }

    @Test
    void burnDoesNotChangeTheSongOrBroadcast() {
        service(discs());
        Song before = deskSong(2);
        sent.clear();
        assertNull(burn(LEADER, 1000));
        assertEquals(before, svc.songAt(DESK).orElseThrow());
        assertEquals(List.of(), sent, "burning changes nothing anyone else sees");
    }

    // ---------- 扣卡与给唱片 ----------

    @Test
    void blankConsumedOnlyWithDisc_noBlank() throws IOException {
        service(discs());
        deskSong(2);
        hands.get(MEMBER.id()).blanks = 0;
        assertEquals(DiscService.NO_BLANK, burn(MEMBER, 1000));
        assertTrue(hands.get(MEMBER.id()).given.isEmpty());
        assertEquals(List.of(), discDirs());
    }

    @Test
    void blankConsumedOnlyWithDisc_snapshotFails() throws IOException {
        SongStore.Mover crash = (from, to) -> {
            if (Files.isDirectory(from)) throw new IOException("crash before move");
            SongStore.ATOMIC_MOVE.move(from, to);
        };
        service(new DiscStore(dir.resolve("discs"), crash));
        deskSong(2);
        assertEquals(DiscService.IO, burn(MEMBER, 1000));
        assertEquals(3, hands.get(MEMBER.id()).blanks);
        assertTrue(hands.get(MEMBER.id()).given.isEmpty());
        assertEquals(List.of(), discDirs());
    }

    @Test
    void blankConsumedOnlyWithDisc_consumeFails() throws IOException {
        service(discs());
        deskSong(2);
        hands.get(MEMBER.id()).consumeWorks = false;
        assertEquals(DiscService.NO_BLANK, burn(MEMBER, 1000));
        assertEquals(3, hands.get(MEMBER.id()).blanks);
        assertTrue(hands.get(MEMBER.id()).given.isEmpty());
        assertEquals(List.of(), discDirs(), "snapshot rolled back");
    }

    @Test
    void noHookMeansNotAvailable() {
        deskSong(2);
        assertEquals(DiscService.UNAVAILABLE, burn(LEADER, 1000));
        assertEquals(3, hands.get(LEADER.id()).blanks);
    }

    @Test
    void tooFarCannotBurn() throws IOException {
        service(discs());
        deskSong(2);
        views.put(MEMBER.id(), new PlayerView(OW, new Vec3(200, 64, 0), true, true));
        assertEquals("too far", burn(MEMBER, 1000));
        assertEquals(0, hookCalls);
        assertEquals(3, hands.get(MEMBER.id()).blanks);
        assertTrue(hands.get(MEMBER.id()).given.isEmpty());
        assertEquals(List.of(), discDirs());
    }

    // ---------- 创造模式（原版惯例：不扣材料） ----------

    @Test
    void creativeKeepsTheBlankAndGetsTheDisc() throws IOException {
        DiscStore store = discs();
        service(store);
        deskSong(2);
        FakeHands h = hands.get(MEMBER.id());
        h.creative = true;
        assertNull(burn(MEMBER, 1000));
        assertEquals(3, h.blanks, "creative does not consume the blank");
        assertEquals(1, h.given.size());
        assertTrue(store.load(h.given.get(0).discId()).isPresent());
        assertEquals(1, discDirs().size());
    }

    @Test
    void creativeStillNeedsABlankInTheInventory() throws IOException {
        service(discs());
        deskSong(2);
        FakeHands h = hands.get(MEMBER.id());
        h.creative = true;
        h.blanks = 0;
        assertEquals(DiscService.NO_BLANK, burn(MEMBER, 1000));
        assertTrue(h.given.isEmpty());
        assertEquals(List.of(), discDirs());
    }

    // ---------- 冷却（每人，I/O 之前） ----------

    @Test
    void secondBurnInsideCooldownRejectedWithoutIo() throws IOException {
        service(discs());
        deskSong(2);
        assertNull(burn(MEMBER, 1000));
        assertEquals(1, hookCalls);
        assertEquals(DiscService.COOLDOWN, burn(MEMBER, 1000 + SongService.BURN_COOLDOWN_MS - 1));
        assertEquals(1, hookCalls, "rejected before the burn hook (no I/O)");
        assertEquals(2, hands.get(MEMBER.id()).blanks);
        assertEquals(1, hands.get(MEMBER.id()).given.size());
        assertEquals(1, discDirs().size());
        // 冷却按人算：别人不受影响
        assertNull(burn(LEADER, 1001));
        assertEquals(2, discDirs().size());
    }

    @Test
    void burnAfterCooldownSucceeds() throws IOException {
        service(discs());
        deskSong(2);
        assertNull(burn(MEMBER, 1000));
        assertNull(burn(MEMBER, 1000 + SongService.BURN_COOLDOWN_MS));
        assertEquals(1, hands.get(MEMBER.id()).blanks);
        assertEquals(2, hands.get(MEMBER.id()).given.size());
        assertEquals(2, discDirs().size());
    }

    @Test
    void storeAccessorIsTheDeskStore() {
        assertSame(songs, svc.store());
    }

    @Test
    void burnOpIsLast() {
        // 线上传的是序号：J2 的 14 个之后先是 BURN（Task 7），再是 SET_CREDITS（Task 13，§19），新操作只能接在后面
        Op[] ops = Op.values();
        assertEquals(14, Op.BURN.ordinal(), "BURN keeps its wire ordinal");
        assertEquals(Op.SET_CREDITS, ops[ops.length - 1], "new ops go at the end (wire ordinal)");
        assertTrue(SongPayloads.Op.BURN.ordinal() > SongPayloads.Op.REMOVE_MEMBER.ordinal());
    }
}
