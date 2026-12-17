package dev.riffcraft.jam.disc;

import dev.riffcraft.ServerConfig;
import dev.riffcraft.jam.disc.DiscPayloads.BurnerState;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportChunk;
import dev.riffcraft.jam.disc.DiscPayloads.DiscImportResult;
import dev.riffcraft.jam.disc.DiscServiceBurnTest.FakeHands;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 刻录机导入（Task 12）：社区文件不可信。服务器收齐后自己严格解析、按自己的上限校验，
 * 并满足"扣了卡就一定给了唱片，没给唱片就不扣卡，不留孤儿快照"。
 */
class DiscServiceImportTest {
    static final String OW = "minecraft:overworld";
    static final BlockPos BURNER = new BlockPos(10, 64, 10);
    static final Actor A = new Actor(new UUID(0, 21), "Alice", false);
    static final Actor B = new Actor(new UUID(0, 22), "Bob", false);
    static final String ERR = "riffcraft.riffsong.error.";
    static final long CLOCK = 1_765_000_000_000L;

    @TempDir Path dir;
    DiscStore store;
    DiscService svc;
    ImportQuota quota;
    Instant day = Instant.parse("2026-12-16T02:00:00Z");
    SongLimits limits = new SongLimits(8, 60, 4194304, 7);
    /** 默认：开着、没有冷却、每天 1000 次——这样冷却和每日上限不会遮住别的测试要看的错误；要测它们的用例自己改。 */
    DiscConfig config = new DiscConfig(true, 0, 1000);
    final Map<UUID, FakeHands> hands = new HashMap<>();
    final Map<UUID, PlayerView> views = new HashMap<>();
    final List<Map.Entry<UUID, CustomPacketPayload>> sent = new ArrayList<>();
    final List<String> lamps = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ServerConfig.reloadFrom(dir.resolve("cfg"));
        store = new DiscStore(dir.resolve("discs"));
        for (Actor a : List.of(A, B)) {
            hands.put(a.id(), new FakeHands(3));
            views.put(a.id(), near());
        }
        service(store);
    }

    static PlayerView near() { return new PlayerView(OW, new Vec3(12, 64, 12), false, true); }

    void service(DiscStore s) {
        store = s;
        quota = new ImportQuota(dir.resolve("data/riffcraft/import-quota.json"), () -> day, ZoneId.of("UTC"));
        SongService songs = new SongService(new SongStore(dir.resolve("songs")), () -> limits, new SongService.Broadcaster() {
            @Override public Collection<UUID> nearby(DeskKey desk) { return Set.of(); }
            @Override public void send(UUID player, CustomPacketPayload msg) {}
        });
        svc = new DiscService(songs, store, hands::get, k -> Direction.NORTH, new DiscTransfers(),
                (k, active, progress) -> lamps.add(active + " " + progress), () -> limits, () -> config, quota);
        svc.wallClock(() -> CLOCK);
        svc.sender((p, m) -> sent.add(Map.entry(p, m)));
    }

    // ───────────── 上传的小工具 ─────────────

    record Upload(UUID id, byte[] file, List<byte[]> chunks) {}

    static Upload upload(byte[] file) {
        List<byte[]> cs = SongPayloads.split(file, SongPayloads.CHUNK_BYTES);
        return new Upload(UUID.randomUUID(), file, cs);
    }

    String begin(Actor a, Upload u, long now) {
        return svc.importBegin(a, views.get(a.id()),
                new DiscImportBegin(BURNER, u.id(), u.file().length, u.chunks().size(), ChunkAssembler.sha256Hex(u.file())), now);
    }

    /** 发完全部块，返回第一个非 null 的结果（null = 全部顺利）。 */
    String chunks(Actor a, Upload u, long now) {
        for (int i = 0; i < u.chunks().size(); i++) {
            // 每块隔 30 ms：不碰每秒 40 块的限速
            String r = svc.importChunk(a, new DiscImportChunk(u.id(), i, u.chunks().get(i)), now + i * 30L);
            if (r != null) return r;
        }
        return null;
    }

    /** 开始 + 发完。 */
    String run(Actor a, byte[] file, long now) {
        Upload u = upload(file);
        String r = begin(a, u, now);
        return r != null ? r : chunks(a, u, now);
    }

    DiscImportResult lastResult(Actor a) {
        DiscImportResult r = null;
        for (var e : sent) if (e.getKey().equals(a.id()) && e.getValue() instanceof DiscImportResult x) r = x;
        return r;
    }

    BurnerState lastState(Actor a) {
        BurnerState r = null;
        for (var e : sent) if (e.getKey().equals(a.id()) && e.getValue() instanceof BurnerState x) r = x;
        return r;
    }

    /** discs/ 下的唱片目录个数（.staging 不算，但它必须是空的或不存在）。 */
    long discCount() throws IOException {
        Path root = dir.resolve("discs");
        if (!Files.isDirectory(root)) return 0;
        Path staging = root.resolve(".staging");
        if (Files.exists(staging)) {
            try (Stream<Path> s = Files.list(staging)) {
                assertEquals(0, s.count(), ".staging must be empty");
            }
        }
        try (Stream<Path> s = Files.list(root)) {
            return s.filter(p -> !p.getFileName().toString().equals(".staging")).count();
        }
    }

    static byte[] good() { return RiffSongFile.write(RiffSongFixtures.small()); }

    // ───────────── 成功 ─────────────

    @Test
    void blankConsumedOnlyWithDisc_success() throws IOException {
        FakeHands h = hands.get(A.id());
        assertNull(run(A, good(), 1000));
        assertEquals(2, h.blanks, "扣 1 张");
        assertEquals(1, h.given.size(), "给 1 张");
        assertEquals(1, discCount());
        MasterDisc d = h.given.get(0);
        assertEquals("Fixture Song", d.name());
        assertEquals(2, d.trackCount());
        assertEquals(List.of("Kai", "Bob"), d.recorders());
        assertEquals("", d.burnedBy(), "导入的唱片没有刻录者");
        assertEquals(CLOCK, d.burnedAtMs());
        assertTrue(store.load(d.discId()).isPresent());
        DiscImportResult r = lastResult(A);
        assertTrue(r.ok());
        assertEquals(DiscService.IMPORTED, r.key());
        assertEquals(2, quota.leftToday(A.id(), new DiscConfig(true, 0, 3)), "成功的导入占 1 次每日次数");
        assertEquals(List.of(DiscService.IMPORTED), h.told);
    }

    @Test
    void creativeKeepsTheBlank() throws IOException {
        FakeHands h = hands.get(A.id());
        h.creative = true;
        assertNull(run(A, good(), 1000));
        assertEquals(3, h.blanks);
        assertEquals(1, h.given.size());
        assertEquals(1, discCount());
    }

    @Test
    void importKeepsCreditsAndColor() throws IOException {
        RiffSong s = new RiffSong("Credited", 120, 4, true, Direction.EAST, RiffSongFixtures.small().tracks(),
                new Credits("Some Artist", "Some Producer", "Some notes"), DyeColor.LIGHT_BLUE);
        assertNull(run(A, RiffSongFile.write(s), 1000));
        MasterDisc d = hands.get(A.id()).given.get(0);
        assertEquals(new Credits("Some Artist", "Some Producer", "Some notes"), d.credits());
        assertEquals(DyeColor.LIGHT_BLUE, d.labelColor());
        assertEquals("", d.burnedBy());
        assertEquals(CLOCK, d.burnedAtMs());
        assertEquals(Direction.EAST, store.load(d.discId()).orElseThrow().deskFacing());
    }

    @Test
    void hostileNamesAreSanitisedNotPaths() throws IOException {
        String json = RiffSongFixtures.songJson(RiffSongFixtures.trackJson(""))
                .replace("\"name\":\"X\"", "\"name\":\"\\u00a7k../../evil\\u0000\"");
        assertNull(run(A, RiffSongFixtures.fileWithJson(json, 1), 1000));
        MasterDisc d = hands.get(A.id()).given.get(0);
        assertEquals("../../evil", d.name(), "只去掉格式码和控制字符");
        try (Stream<Path> s = Files.list(dir.resolve("discs"))) {
            assertEquals(List.of(d.discId().toString()), s.map(p -> p.getFileName().toString()).toList());
        }
        assertFalse(Files.exists(dir.resolve("evil")));
        assertFalse(Files.exists(dir.getParent().resolve("evil")));
    }

    // ───────────── 恶意文件：每个都触发它自己的那一个错误 ─────────────

    record Bad(String name, byte[] file, String key) {
        @Override public String toString() { return name; }
    }

    static byte[] withLength(byte[] file, int firstSectionLength) {
        byte[] b = file.clone();
        b[7] = (byte) (firstSectionLength >>> 24); b[8] = (byte) (firstSectionLength >>> 16);
        b[9] = (byte) (firstSectionLength >>> 8); b[10] = (byte) firstSectionLength;
        return b;
    }

    /** 一条音轨，皮肤段换成给定的 PNG。 */
    static byte[] withSkin(byte[] png) {
        return RiffSongFixtures.assemble(RiffSongFile.VERSION, List.of(
                RiffSongFixtures.Section.json(RiffSongFixtures.songJson(RiffSongFixtures.trackJson(""))),
                new RiffSongFixtures.Section(RiffSongFile.TRACK_OPUS, RiffSongFixtures.opus(2)),
                new RiffSongFixtures.Section(RiffSongFile.TRACK_TIMELINE, RiffSongFixtures.timeline(0)),
                new RiffSongFixtures.Section(RiffSongFile.TRACK_SKIN, png)));
    }

    static byte[] tracks(int n) {
        String[] t = new String[n];
        Arrays.fill(t, RiffSongFixtures.trackJson(""));
        return RiffSongFixtures.fileWithJson(RiffSongFixtures.songJson(String.join(",", t)), n);
    }

    /** 一首只有一条音轨、音频约 bytes 字节的歌（70 帧大帧：采样数对得上，所以只会撞到"歌曲太大"）。 */
    static byte[] heavy(int frameBytes) {
        List<byte[]> frames = new ArrayList<>();
        for (int i = 0; i < 70; i++) frames.add(new byte[frameBytes]);
        byte[] opus = new dev.riffcraft.jam.song.OpusTrackFile(312, frames).encode();
        TrackMeta m = RiffSongFixtures.small().tracks().get(0).meta();
        TrackMeta big = RiffSongFixtures.meta("Kai", 67200, m.volume(), m.offset(), m.yaw(), m.guitarId(), m.color(),
                m.strapColor(), m.strung(), m.skinPng(), false);
        return RiffSongFile.write(new RiffSong("Heavy", 120, 4, false, Direction.NORTH,
                List.of(new RiffSong.Track(big, opus, RiffSongFixtures.timeline(0)))));
    }

    static Stream<Bad> malicious() {
        byte[] trailing = Arrays.copyOf(good(), good().length + 3);
        return Stream.of(
                new Bad("version 2", RiffSongFixtures.assemble(2, List.of(RiffSongFixtures.Section.json(RiffSongFixtures.songJson("")))),
                        ERR + "unsupported_version"),
                new Bad("length 0x7FFFFFF0", withLength(good(), 0x7FFFFFF0), ERR + "truncated"),
                new Bad("33 tracks", tracks(33), ERR + "too_many_tracks"),
                new Bad("128x128 skin", withSkin(RiffSongFixtures.png(128, 128, 64)), ERR + "bad_skin"),
                new Bad("17 KB skin", withSkin(RiffSongFixtures.png(64, 64, 17 * 1024)), ERR + "bad_skin"),
                new Bad("NaN offset", RiffSongFixtures.oneTrackWith("[1.5,0.0,-2.0]", "[NaN,0.0,-2.0]"), ERR + "bad_json"),
                new Bad("unknown field", RiffSongFixtures.fileWithJson(
                        RiffSongFixtures.songJson(RiffSongFixtures.trackJson(",\"extra\":1")), 1), ERR + "unknown_field"),
                new Bad("trailing bytes", trailing, ERR + "trailing_bytes"),
                new Bad("9 tracks (default limit 8)", tracks(9), ERR + "track_limit"),
                new Bad("61 s track", RiffSongFixtures.oneTrackWith("\"samples\":1920", "\"samples\":2928000"), ERR + "track_too_long"),
                new Bad("over 4 MB", heavy(61_000), ERR + "song_size"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malicious")
    void maliciousFilesRejectNothingConsumed(Bad bad) throws IOException {
        FakeHands h = hands.get(A.id());
        Upload u = upload(bad.file());
        // 声明的大小都在上限内，所以会被收下并拼完，再由服务器自己解析、检查
        assertNull(begin(A, u, 1000), "declared size is within limits: " + bad);
        assertEquals(bad.key(), chunks(A, u, 1000));
        assertEquals(3, h.blanks, "空白唱片数不变");
        assertTrue(h.given.isEmpty(), "没有 giveMaster");
        assertEquals(0, discCount(), "discs/ 下没有新目录，.staging 为空");
        DiscImportResult r = lastResult(A);
        assertFalse(r.ok());
        assertEquals(bad.key(), r.key());
        assertEquals(u.id(), r.uploadId());
        assertEquals(3, quota.leftToday(A.id(), new DiscConfig(true, 0, 3)), "失败的导入不占每日次数");
        // 这次上传已作废：再发块没人理
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(A, new DiscImportChunk(u.id(), 0, new byte[]{1}), 1001));
    }

    @Test
    void awkwardGuitarIdIsCleanedNotRejected() throws IOException {
        byte[] f = RiffSongFixtures.oneTrackWith("riffcraft:test_guitar", "../../etc/passwd");
        assertNull(run(A, f, 1000));
        assertEquals("", store.load(hands.get(A.id()).given.get(0).discId()).orElseThrow().song().tracks().get(0).guitarId());
    }

    @Test
    void serverReparsesEvenIfClientCheckPassed() throws IOException {
        limits = new SongLimits(2, 60, 4194304, 7);   // 服务器只允许 2 轨；客户端按旧的 BurnerState 预检过了
        assertEquals(ERR + "track_limit", run(A, tracks(3), 1000));
        assertEquals("2", lastResult(A).arg());
        assertEquals(3, hands.get(A.id()).blanks);
        assertEquals(0, discCount());
    }

    @Test
    void sha256MismatchWritesNothing() throws IOException {
        byte[] f = good();
        Upload u = upload(f);
        assertNull(svc.importBegin(A, views.get(A.id()), new DiscImportBegin(BURNER, u.id(), f.length, u.chunks().size(),
                "00".repeat(32)), 1000));
        assertEquals(DiscService.BAD_TRANSFER, chunks(A, u, 1000));
        assertEquals(3, hands.get(A.id()).blanks);
        assertEquals(0, discCount());
    }

    @Test
    void duplicateChunkDropsTheUpload() throws IOException {
        byte[] f = new byte[SongPayloads.CHUNK_BYTES + 10];
        Upload u = upload(f);
        assertNull(svc.importBegin(A, views.get(A.id()), new DiscImportBegin(BURNER, u.id(), f.length, 2, ChunkAssembler.sha256Hex(f)), 0));
        assertNull(svc.importChunk(A, new DiscImportChunk(u.id(), 0, u.chunks().get(0)), 0));
        assertEquals(DiscService.BAD_TRANSFER, svc.importChunk(A, new DiscImportChunk(u.id(), 0, u.chunks().get(0)), 0));
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(A, new DiscImportChunk(u.id(), 1, u.chunks().get(1)), 0));
    }

    // ───────────── 开始前的检查（都在任何 I/O 之前） ─────────────

    @Test
    void importDisabledRejected() throws IOException {
        config = new DiscConfig(false, 0, 1000);
        Upload u = upload(good());
        assertEquals(DiscService.IMPORT_DISABLED, begin(A, u, 1000));
        assertEquals(DiscService.IMPORT_DISABLED, lastResult(A).key());
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(A, new DiscImportChunk(u.id(), 0, u.chunks().get(0)), 1000));
        assertEquals(0, discCount());
        assertFalse(lastState(A).importEnabled(), "界面要知道导入被关了");
    }

    @Test
    void tooFarOrOfflineRejected() {
        views.put(A.id(), new PlayerView(OW, new Vec3(30, 64, 30), false, true));
        assertEquals(DiscService.TOO_FAR, begin(A, upload(good()), 1000));
        views.put(A.id(), new PlayerView(OW, new Vec3(12, 64, 12), false, false));
        assertEquals(DiscService.TOO_FAR, begin(A, upload(good()), 3000), "已掉线的视图不算");
        assertEquals(DiscService.TOO_FAR, svc.importBegin(A, null, new DiscImportBegin(BURNER, UUID.randomUUID(), 1, 1,
                "ab".repeat(32)), 5000));
        assertEquals(0, quota.cooldownLeftMs(A.id(), 5000, new DiscConfig(true, 60, 10)), "被拒绝的请求不开始冷却");
    }

    @Test
    void noBlankAtBeginRejected() throws IOException {
        hands.get(A.id()).blanks = 0;
        assertEquals(DiscService.NO_BLANK, begin(A, upload(good()), 1000));
        assertEquals(0, discCount());
        assertEquals(DiscService.NO_BLANK, lastResult(A).key());
    }

    @Test
    void declaredOversizeRejectedBeforeAssembler() {
        config = new DiscConfig(true, 60, 10);
        int max = RiffSongFile.maxFileBytes(limits);
        UUID id = UUID.randomUUID();
        int total = max + 1;
        int count = (total + SongPayloads.CHUNK_BYTES - 1) / SongPayloads.CHUNK_BYTES;
        assertEquals(DiscService.IMPORT_TOO_LARGE, svc.importBegin(A, views.get(A.id()),
                new DiscImportBegin(BURNER, id, total, count, "ab".repeat(32)), 1000));
        assertEquals(String.valueOf(max), lastResult(A).arg());
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(A, new DiscImportChunk(id, 0, new byte[]{1}), 1000), "没有拼装器可喂");
        assertEquals(0, quota.cooldownLeftMs(A.id(), 1000, config), "被拒绝的请求不开始冷却");
        // 刚好是上限的可以收
        UUID ok = UUID.randomUUID();
        int c2 = (max + SongPayloads.CHUNK_BYTES - 1) / SongPayloads.CHUNK_BYTES;
        assertNull(svc.importBegin(A, views.get(A.id()), new DiscImportBegin(BURNER, ok, max, c2, "ab".repeat(32)), 2000));
    }

    @Test
    void cooldown60s() {
        config = new DiscConfig(true, 60, 1000);
        assertNull(run(A, good(), 1_000));
        assertEquals(ImportQuota.COOLDOWN, begin(A, upload(good()), 1_000 + 59_000));
        assertEquals(ImportQuota.COOLDOWN, lastResult(A).key());
        assertNull(begin(A, upload(good()), 1_000 + 60_000));
        assertNull(begin(B, upload(good()), 1_000), "别的玩家不受影响");
    }

    @Test
    void failedAttemptsCountTowardsTheCooldown() {
        config = new DiscConfig(true, 60, 1000);
        assertEquals(ERR + "bad_magic", run(A, new byte[]{1, 2, 3, 4, 5, 6, 7, 8}, 1_000));
        assertEquals(ImportQuota.COOLDOWN, begin(A, upload(good()), 2_000));
        assertEquals(3, hands.get(A.id()).blanks);
    }

    @Test
    void dailyCap10ResetsNextDay() {
        config = new DiscConfig(true, 0, 10);
        hands.get(A.id()).blanks = 20;
        for (int i = 0; i < 10; i++) assertNull(run(A, good(), 1000 + i * 1000L), "import " + i);   // 每秒最多 2 个 Begin
        assertEquals(10, hands.get(A.id()).given.size());
        assertEquals(ImportQuota.DAILY_CAP, begin(A, upload(good()), 20_000));
        assertEquals(0, lastState(A).importsLeftToday());
        day = day.plusSeconds(24 * 3600);
        assertNull(begin(A, upload(good()), 30_000));
        assertEquals(10, lastState(A).importsLeftToday(), "新的一天重新数");
    }

    @Test
    void oneImportInFlightPerPlayer() {
        Upload first = upload(good());
        assertNull(begin(A, first, 1000));
        assertEquals(DiscService.IMPORTING, begin(A, upload(good()), 1001));
        assertNull(begin(B, upload(good()), 1001), "别的玩家照常");
        // 第一个还能继续、不被第二个请求弄坏
        assertNull(chunks(A, first, 1002));
        assertEquals(2, hands.get(A.id()).blanks);
        // 做完之后可以再开
        assertNull(begin(A, upload(good()), 2003));
    }

    @Test
    void beginAndChunkRateLimits() {
        config = new DiscConfig(false, 0, 1000);   // 便宜地被拒绝，限速要在它之前
        assertEquals(DiscService.IMPORT_DISABLED, begin(A, upload(good()), 5000));
        assertEquals(DiscService.IMPORT_DISABLED, begin(A, upload(good()), 5001));
        assertEquals(SongService.RATE_LIMITED, begin(A, upload(good()), 5002), "每秒最多 2 个 Begin");
        assertEquals(DiscService.IMPORT_DISABLED, begin(A, upload(good()), 6002), "下一秒又可以");
        // 块：每秒 40 个
        config = new DiscConfig(true, 0, 1000);
        Upload u = upload(new byte[SongPayloads.CHUNK_BYTES * 45]);
        assertNull(begin(B, u, 7000));
        for (int i = 0; i < 40; i++) assertNull(svc.importChunk(B, new DiscImportChunk(u.id(), i, u.chunks().get(i)), 7000));
        assertEquals(SongService.RATE_LIMITED, svc.importChunk(B, new DiscImportChunk(u.id(), 40, u.chunks().get(40)), 7000));
        assertNull(svc.importChunk(B, new DiscImportChunk(u.id(), 40, u.chunks().get(40)), 8000));
    }

    // ───────────── 空白唱片与竞态（Review Focus 4） ─────────────

    @Test
    void blankConsumedOnlyWithDisc_twoImportsOneBlank() throws IOException {
        FakeHands h = hands.get(A.id());
        h.blanks = 1;
        // 同时两个：第二个被"同时只能一个"挡住
        Upload a = upload(good());
        assertNull(begin(A, a, 1000));
        assertEquals(DiscService.IMPORTING, begin(A, upload(good()), 1000));
        assertNull(chunks(A, a, 1000));
        // 先后两个、中间不补卡：第二个以 NO_BLANK 失败
        assertEquals(DiscService.NO_BLANK, run(A, good(), 2000));
        assertEquals(0, h.blanks);
        assertEquals(1, h.given.size(), "总共只发出一张母带唱片");
        assertEquals(1, discCount());
    }

    @Test
    void blankConsumedOnlyWithDisc_blankDroppedMidUpload() throws IOException {
        FakeHands h = hands.get(A.id());
        h.blanks = 1;
        Upload u = upload(good());
        assertNull(begin(A, u, 1000));
        h.blanks = 0;   // 上传途中把空白唱片丢了
        assertEquals(DiscService.NO_BLANK, chunks(A, u, 1000));
        assertTrue(h.given.isEmpty());
        assertEquals(0, discCount());
        assertEquals(0, h.blanks);
    }

    @Test
    void blankConsumedOnlyWithDisc_blankVanishesAtConsume() throws IOException {
        // 数得到、扣不掉（这一瞬间被丢了）：已经写好的快照要删掉，不给唱片
        FakeHands h = hands.get(A.id());
        h.consumeWorks = false;
        assertEquals(DiscService.NO_BLANK, run(A, good(), 1000));
        assertTrue(h.given.isEmpty());
        assertEquals(3, h.blanks);
        assertEquals(0, discCount());
    }

    @Test
    void blankConsumedOnlyWithDisc_snapshotWriteFails() throws IOException {
        service(new DiscStore(dir.resolve("discs"), (from, to) -> { throw new IOException("disk full"); }));
        FakeHands h = hands.get(A.id());
        assertEquals(DiscService.IMPORT_IO, run(A, good(), 1000));
        assertEquals(3, h.blanks, "空白唱片数不变");
        assertTrue(h.given.isEmpty());
        assertEquals(0, discCount());
        assertEquals(DiscService.IMPORT_IO, lastResult(A).key());
        assertEquals(3, quota.leftToday(A.id(), new DiscConfig(true, 0, 3)));
    }

    // ───────────── 超时、下线、走远、灯 ─────────────

    @Test
    void timeoutAndLogoutDropUpload() throws IOException {
        byte[] f = new byte[SongPayloads.CHUNK_BYTES * 3];
        Upload u = upload(f);
        assertNull(begin(A, u, 1000));
        assertNull(svc.importChunk(A, new DiscImportChunk(u.id(), 0, u.chunks().get(0)), 31_000));
        svc.tick(31_000 + 59_999, views::get);   // 距上一块不到 60 秒：还在
        assertNull(svc.importChunk(A, new DiscImportChunk(u.id(), 1, u.chunks().get(1)), 31_000 + 59_999));
        svc.tick(31_000 + 59_999 + 60_000, views::get);   // 60 秒没有新块：作废
        DiscImportResult r = lastResult(A);
        assertFalse(r.ok());
        assertEquals(DiscService.TIMEOUT, r.key());
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(A, new DiscImportChunk(u.id(), 2, u.chunks().get(2)), 200_000));
        assertEquals(3, hands.get(A.id()).blanks);
        assertEquals(0, discCount());
        // 下线
        Upload v = upload(f);
        assertNull(begin(B, v, 300_000));
        svc.forget(B.id());
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(B, new DiscImportChunk(v.id(), 0, v.chunks().get(0)), 300_001));
    }

    @Test
    void walkingAwayOrDisconnectingCancelsTheUpload() {
        byte[] f = new byte[SongPayloads.CHUNK_BYTES * 3];
        Upload u = upload(f);
        assertNull(begin(A, u, 1000));
        views.put(A.id(), new PlayerView(OW, new Vec3(12 + 8.5, 64, 10), false, true));   // 离主格中心 > 8 格
        svc.tick(1050, views::get);
        assertEquals(DiscService.TOO_FAR, lastResult(A).key());
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(A, new DiscImportChunk(u.id(), 0, u.chunks().get(0)), 1060));
        // 恰好 8 格内的不取消
        views.put(B.id(), new PlayerView(OW, new Vec3(10.5 + 7.9, 64.5, 10.5), false, true));
        Upload w = upload(f);
        assertNull(begin(B, w, 1000));
        svc.tick(1050, views::get);
        assertNull(svc.importChunk(B, new DiscImportChunk(w.id(), 0, w.chunks().get(0)), 1060));
        // 掉线（view 为 null / offline）：丢掉，不再有人收结果
        views.put(B.id(), new PlayerView(OW, near().pos(), false, false));
        svc.tick(1100, views::get);
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(B, new DiscImportChunk(w.id(), 1, w.chunks().get(1)), 1110));
    }

    @Test
    void lampsFollowUploadProgress() {
        byte[] f = new byte[SongPayloads.CHUNK_BYTES * 4];
        Upload u = upload(f);
        assertNull(begin(A, u, 1000));
        svc.tick(1000, views::get);
        assertEquals(List.of("true 0"), lamps);
        assertNull(svc.importChunk(A, new DiscImportChunk(u.id(), 0, u.chunks().get(0)), 1000));
        assertNull(svc.importChunk(A, new DiscImportChunk(u.id(), 1, u.chunks().get(1)), 1000));
        svc.tick(1050, views::get);
        assertEquals("true 2", lamps.get(lamps.size() - 1));
        assertTrue(svc.activeAt(new DeskKey(OW, BURNER)));
        // 上传断了：灯熄
        views.put(A.id(), new PlayerView(OW, new Vec3(99, 64, 99), false, true));
        svc.tick(1100, views::get);
        svc.tick(1150, views::get);
        assertEquals("false 0", lamps.get(lamps.size() - 1));
        assertFalse(svc.activeAt(new DeskKey(OW, BURNER)));
    }

    @Test
    void lampsFlashFullOnSuccessThenGoOut() {
        assertNull(run(A, good(), 2000));
        svc.tick(2050, views::get);
        assertEquals("true 4", lamps.get(lamps.size() - 1));
        svc.tick(2100, views::get);
        assertEquals("false 0", lamps.get(lamps.size() - 1));
    }

    // ───────────── 刻录机状态 ─────────────

    @Test
    void burnerStateReflectsQuotaAndConfig() {
        config = new DiscConfig(true, 60, 5);
        svc.sendBurnerState(A.id(), BURNER, 0);
        BurnerState s = lastState(A);
        assertEquals(BURNER, s.burner());
        assertTrue(s.importEnabled());
        assertEquals(0, s.cooldownLeftMs());
        assertEquals(5, s.importsLeftToday());
        assertEquals(8, s.maxTracks());
        assertEquals(60, s.maxTrackSeconds());
        assertEquals(4194304, s.maxBytesPerSong());
        assertNull(run(A, good(), 10_000));
        s = lastState(A);
        assertEquals(4, s.importsLeftToday());
        svc.sendBurnerState(A.id(), BURNER, 10_000 + 20_000);
        assertEquals(40_000, lastState(A).cooldownLeftMs());
    }

    // ───────────── 修复一轮：服务器总量上限、绝对期限、块顺序、限速回复、刻录机被拆 ─────────────

    Actor extra(int n) {
        Actor a = new Actor(new UUID(0, 100 + n), "P" + n, false);
        hands.put(a.id(), new FakeHands(3));
        views.put(a.id(), near());
        return a;
    }

    @Test
    void serverWideCapRejectsTheNextBeginAndFreesWhenOneEnds() {
        config = new DiscConfig(true, 60, 1000);
        List<Actor> players = new ArrayList<>(List.of(A, B));
        for (int i = 0; i < DiscService.MAX_CONCURRENT_IMPORTS - 2; i++) players.add(extra(i));
        for (Actor a : players) assertNull(begin(a, upload(new byte[SongPayloads.CHUNK_BYTES * 2]), 1000), a.name());
        Actor late = extra(50);
        assertEquals(DiscService.SERVER_BUSY, begin(late, upload(good()), 1000));
        assertEquals(DiscService.SERVER_BUSY, lastResult(late).key());
        assertEquals(0, quota.cooldownLeftMs(late.id(), 1000, config), "被拒绝的请求不开始冷却");
        svc.forget(A.id());   // 有一个结束了：位置空出来
        assertNull(begin(late, upload(good()), 2000));
    }

    @Test
    void finishedImportsDoNotCountTowardsTheCap() {
        for (int i = 0; i < DiscService.MAX_CONCURRENT_IMPORTS + 2; i++) {
            Actor a = extra(i);
            assertNull(run(a, good(), 1000), "import " + i);   // 每个都做完：不占位置
        }
    }

    @Test
    void trickleIsAbortedAtTheAbsoluteDeadlineAndFreesTheBuffer() {
        Upload u = upload(new byte[SongPayloads.CHUNK_BYTES * 4]);
        assertNull(begin(A, u, 1000));
        // 每次都在 60 秒内发一块：停滞超时永远不会触发
        assertNull(svc.importChunk(A, new DiscImportChunk(u.id(), 0, u.chunks().get(0)), 50_000));
        svc.tick(50_000, views::get);
        assertNull(svc.importChunk(A, new DiscImportChunk(u.id(), 1, u.chunks().get(1)), 100_000));
        svc.tick(100_000, views::get);
        assertNull(lastResult(A), "还在期限之内");
        svc.tick(1000 + DiscService.IMPORT_DEADLINE_MS, views::get);
        assertEquals(DiscService.TIMEOUT, lastResult(A).key());
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(A, new DiscImportChunk(u.id(), 2, u.chunks().get(2)), 121_001));
        assertFalse(svc.activeAt(new DeskKey(OW, BURNER)), "缓冲已释放，灯也熄了");
    }

    @Test
    void chunksMustArriveInOrder() throws IOException {
        Upload u = upload(new byte[SongPayloads.CHUNK_BYTES * 3]);
        assertNull(begin(A, u, 1000));
        assertEquals(DiscService.BAD_TRANSFER, svc.importChunk(A, new DiscImportChunk(u.id(), 1, u.chunks().get(1)), 1000));
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(A, new DiscImportChunk(u.id(), 0, u.chunks().get(0)), 1000));
        assertEquals(DiscService.BAD_TRANSFER, lastResult(A).key());
        assertEquals(0, discCount());
    }

    @Test
    void badBurnerRepliesPassTheBeginLimiter() {
        UUID id = UUID.randomUUID();
        assertTrue(svc.replyBadBurner(A.id(), id, 5000));
        assertTrue(svc.replyBadBurner(A.id(), id, 5001));
        int before = sent.size();
        assertFalse(svc.replyBadBurner(A.id(), id, 5002), "每秒最多 2 个");
        assertEquals(before, sent.size(), "被限速的不回包");
        assertEquals(DiscService.TOO_FAR, lastResult(A).key());
        assertTrue(svc.replyBadBurner(A.id(), id, 6002), "下一秒又可以");
    }

    @Test
    void burnerRemovedMidUploadCancelsTheImport() {
        boolean[] present = {true};
        svc.burnerPresent(k -> present[0]);
        Upload u = upload(new byte[SongPayloads.CHUNK_BYTES * 3]);
        assertNull(begin(A, u, 1000));
        svc.tick(1050, views::get);
        assertNull(lastResult(A));
        present[0] = false;
        svc.tick(1100, views::get);
        assertEquals(DiscService.BURNER_GONE, lastResult(A).key());
        assertFalse(lastResult(A).ok());
        assertEquals(DiscService.NO_IMPORT, svc.importChunk(A, new DiscImportChunk(u.id(), 0, u.chunks().get(0)), 1110));
        assertFalse(svc.activeAt(new DeskKey(OW, BURNER)));
    }
}
