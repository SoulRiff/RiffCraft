package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static dev.riffcraft.jam.disc.RiffSongFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

class RiffSongFileTest {

    static RiffSongException rejects(byte[] file) {
        return assertThrows(RiffSongException.class, () -> RiffSongFile.read(file));
    }

    static void rejects(byte[] file, String key) {
        assertEquals(key, rejects(file).problem().key());
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    // ───────────── 往返与 golden ─────────────

    @Test
    void roundTripPreservesEverything() throws IOException {
        RiffSong in = small();
        RiffSong out = RiffSongFile.read(RiffSongFile.write(in));
        assertEquals(in.name(), out.name());
        assertEquals(in.bpm(), out.bpm());
        assertEquals(in.bars(), out.bars());
        assertEquals(in.metronome(), out.metronome());
        assertEquals(in.deskFacing(), out.deskFacing());
        assertEquals(in.tracks().size(), out.tracks().size());
        for (int i = 0; i < in.tracks().size(); i++) {
            RiffSong.Track a = in.tracks().get(i), b = out.tracks().get(i);
            TrackMeta m = a.meta(), n = b.meta();
            assertNotEquals(m.id(), n.id(), "音轨 id 在读时重新生成");
            assertEquals(RiffSongFile.recorderUuid(m.recorderName()), n.recorder());
            byte[] all = concat(a.opus(), a.timeline());
            assertEquals(ChunkAssembler.sha256Hex(all), n.sha256());
            assertEquals(all.length, n.bytes());
            // 其余字段逐个相等：把 id / sha256 / bytes 换成读出的值再整体比较
            TrackMeta expected = new TrackMeta(n.id(), m.recorder(), m.recorderName(), n.sha256(), n.bytes(),
                    m.samples(), m.volume(), m.muted(), m.solo(), m.offset(), m.yaw(), m.guitarId(), m.color(),
                    m.strapColor(), m.strung(), m.skinPng(), "", m.slimArms());
            assertEquals(expected, n);
            assertArrayEquals(a.opus(), b.opus());
            assertArrayEquals(a.timeline(), b.timeline());
        }
        // 再读一次：id 又是新的，sha256 一样
        RiffSong again = RiffSongFile.read(RiffSongFile.write(in));
        assertNotEquals(out.tracks().get(0).meta().id(), again.tracks().get(0).meta().id());
        assertEquals(out.tracks().get(0).meta().sha256(), again.tracks().get(0).meta().sha256());
    }

    @Test
    void writeMatchesGolden() throws IOException {
        assertArrayEquals(golden(), RiffSongFile.write(small()),
                "格式变了：改格式要升 VERSION，并用 RiffSongFixtures.main 重新生成 golden");
    }

    @Test
    void readsGoldenV1() throws IOException {
        RiffSong s = RiffSongFile.read(golden());
        assertEquals("Fixture Song", s.name());
        assertEquals(120, s.bpm());
        assertEquals(4, s.bars());
        assertTrue(s.metronome());
        assertEquals(Direction.NORTH, s.deskFacing());
        assertEquals(2, s.tracks().size());
        TrackMeta kai = s.tracks().get(0).meta();
        assertEquals("Kai", kai.recorderName());
        assertEquals(1920, kai.samples());
        assertEquals(0.8f, kai.volume());
        assertEquals(new Vec3(1.5, 0, -2), kai.offset());
        assertEquals(180f, kai.yaw());
        assertEquals("riffcraft:test_guitar", kai.guitarId());
        assertEquals(0x3366CC, kai.color());
        assertEquals(14, kai.strapColor());
        assertTrue(kai.strung());
        assertArrayEquals(png(64, 32, 64), kai.skinPng());
        assertFalse(kai.slimArms());
        TrackMeta bob = s.tracks().get(1).meta();
        assertEquals("Bob", bob.recorderName());
        assertTrue(bob.muted());
        assertTrue(bob.solo());
        assertEquals(-1, bob.strapColor());
        assertEquals(0, bob.skinPng().length);
        assertTrue(bob.slimArms());
    }

    @Test
    void fileHasNoSkinTexturesOrProfile() throws IOException {
        // 隐私：textures 属性里有 profileId / profileName，不进文件（F20）
        RiffSong.Track t = small().tracks().get(0);
        TrackMeta m = t.meta();
        TrackMeta withTex = new TrackMeta(m.id(), m.recorder(), m.recorderName(), m.sha256(), m.bytes(), m.samples(),
                m.volume(), m.muted(), m.solo(), m.offset(), m.yaw(), m.guitarId(), m.color(), m.strapColor(),
                m.strung(), m.skinPng(), "eyJwcm9maWxlSWQiOiJzZWNyZXQifQ==", m.slimArms());
        RiffSong s = new RiffSong("x", 120, 4, true, Direction.NORTH,
                List.of(new RiffSong.Track(withTex, t.opus(), t.timeline())));
        byte[] file = RiffSongFile.write(s);
        String text = new String(file, StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("skinTextures"));
        assertFalse(text.contains("eyJwcm9maWxlSWQi"));
        assertFalse(text.contains(m.recorder().toString()));
        assertEquals("", RiffSongFile.read(file).tracks().get(0).meta().skinTextures());
        // 带 skinTextures 字段的文件不是 v1，按未知字段拒绝
        rejects(fileWithJson(songJson(trackJson(",\"skinTextures\":\"x\"")), 1), "unknown_field");
    }

    @Test
    void recorderUuidDerivedFromName() {
        assertEquals(UUID.nameUUIDFromBytes("riffsong:Kai".getBytes(StandardCharsets.UTF_8)),
                RiffSongFile.recorderUuid("Kai"));
    }

    @Test
    void maxFileBytesFormula() {
        SongLimits l = SongLimits.DEFAULTS;
        assertEquals(l.maxBytesPerSong() + l.maxTracks() * (SongPayloads.MAX_SKIN_PNG + 64)
                + RiffSongFile.MAX_JSON + 64, RiffSongFile.maxFileBytes(l));
        SongLimits max = new SongLimits(SongLimits.TRACKS_MAX, SongLimits.SECONDS_MAX, SongLimits.BYTES_MAX, 7);
        assertEquals(RiffSongFile.HARD_MAX_FILE, RiffSongFile.maxFileBytes(max), "不超过硬上限");
    }

    // ───────────── 文件结构 ─────────────

    @Test
    void rejectsBadMagic() throws IOException {
        byte[] f = golden();
        f[0] = 'X';
        rejects(f, "bad_magic");
    }

    @Test
    void rejectsVersion2() throws IOException {
        byte[] f = golden();
        f[5] = 2;
        RiffSongException e = rejects(f);
        assertEquals("unsupported_version", e.problem().key());
        assertEquals("2", e.problem().arg());
        assertEquals("riffcraft.riffsong.error.unsupported_version", e.problem().langKey());
    }

    @Test
    void rejectsTrailingBytes() throws IOException {
        rejects(concat(golden(), new byte[]{0}), "trailing_bytes");
    }

    @Test
    void rejectsWrongSectionOrder() {
        rejects(assemble(1, List.of(Section.json(songJson(trackJson(""))),
                new Section(RiffSongFile.TRACK_TIMELINE, timeline(0)),
                new Section(RiffSongFile.TRACK_OPUS, opus(2)),
                new Section(RiffSongFile.TRACK_SKIN, new byte[0]))), "bad_section");
        rejects(assemble(1, List.of(new Section(RiffSongFile.TRACK_OPUS, opus(2)))), "bad_section");
    }

    @Test
    void rejectsMissingSections() {
        rejects(assemble(1, List.of(Section.json(songJson(trackJson(""))),
                new Section(RiffSongFile.TRACK_OPUS, opus(2)))), "truncated");
    }

    @Test
    void rejectsUnknownJsonField() {
        RiffSongException e = rejects(fileWithJson(songJson(trackJson(",\"evil\":1")), 1));
        assertEquals("unknown_field", e.problem().key());
        assertEquals("evil", e.problem().arg());
        rejects(fileWithJson(songJson(trackJson("")).replace("{\"format\"", "{\"x\":0,\"format\""), 1),
                "unknown_field");
    }

    @Test
    void rejectsMissingJsonField() {
        RiffSongException e = rejects(fileWithJson(songJson(trackJson("").replace(",\"slimArms\":false", "")), 1));
        assertEquals("missing_field", e.problem().key());
        assertEquals("slimArms", e.problem().arg());
        rejects(fileWithJson(songJson(trackJson("")).replace("\"bpm\":120,", ""), 1), "missing_field");
    }

    @Test
    void rejectsDuplicateJsonField() {
        rejects(fileWithJson(songJson(trackJson(",\"strung\":false")), 1), "duplicate_field");
    }

    @Test
    void rejectsLenientJson() {
        String ok = songJson(trackJson(""));
        rejects(fileWithJson(ok.replace("\"name\":\"X\"", "'name':'X'"), 1), "bad_json");
        rejects(fileWithJson("/* hi */" + ok, 1), "bad_json");
        rejects(fileWithJson(ok + " {}", 1), "bad_json");
        rejects(fileWithJson(ok.replace("\"bpm\":120", "\"bpm\":\"120\""), 1), "bad_field");
        rejects(fileWithJson("", 1), "bad_json");
        // 非法 UTF-8
        List<Section> s = new ArrayList<>();
        byte[] json = ok.getBytes(StandardCharsets.UTF_8);
        json[json.length - 3] = (byte) 0xC3;
        s.add(new Section(RiffSongFile.SONG_JSON, json));
        rejects(assemble(1, s), "bad_json");
    }

    @Test
    void hugeLengthRejectedBeforeAllocation() throws IOException {
        RiffSongFile.read(golden());   // 预热类加载
        byte[] f = new byte[20];
        f[0] = 'R'; f[1] = 'S'; f[2] = 'N'; f[3] = 'G';
        f[5] = 1;
        f[6] = RiffSongFile.SONG_JSON;
        f[7] = 0x7F; f[8] = (byte) 0xFF; f[9] = (byte) 0xFF; f[10] = (byte) 0xF0;
        long t0 = System.nanoTime();
        rejects(f, "truncated");
        assertTrue(System.nanoTime() - t0 < 50_000_000L, "必须在分配前拒绝");
    }

    @Test
    void rejectsOversizeJsonSection() {
        StringBuilder pad = new StringBuilder();
        while (pad.length() <= RiffSongFile.MAX_JSON) pad.append("          ");
        rejects(fileWithJson(pad + songJson(trackJson("")), 1), "json_too_large");
    }

    @Test
    void rejectsFileOverHardCap() {
        rejects(new byte[RiffSongFile.HARD_MAX_FILE + 1], "file_too_large");
    }

    // ───────────── 内容 ─────────────

    @Test
    void rejects33Tracks() {
        String t = String.join(",", Collections.nCopies(33, trackJson("")));
        rejects(fileWithJson(songJson(t), 33), "too_many_tracks");
        String ok = String.join(",", Collections.nCopies(32, trackJson("")));
        assertDoesNotThrow(() -> RiffSongFile.read(fileWithJson(songJson(ok), 32)));
    }

    static byte[] withSkin(byte[] skin) {
        return assemble(1, List.of(Section.json(songJson(trackJson(""))),
                new Section(RiffSongFile.TRACK_OPUS, opus(2)),
                new Section(RiffSongFile.TRACK_TIMELINE, timeline(0)),
                new Section(RiffSongFile.TRACK_SKIN, skin)));
    }

    @Test
    void rejectsSkin128() {
        rejects(withSkin(png(128, 128, 64)), "bad_skin");
    }

    @Test
    void rejectsSkin17KB() {
        rejects(withSkin(png(64, 64, 17 * 1024)), "bad_skin");
        assertDoesNotThrow(() -> RiffSongFile.read(withSkin(png(64, 64, 16 * 1024))));
        assertDoesNotThrow(() -> RiffSongFile.read(withSkin(new byte[0])));
    }

    @Test
    void rejectsNaNOffset() {
        rejects(oneTrackWith("[1.5,0.0,-2.0]", "[NaN,0.0,-2.0]"), "bad_json");
        rejects(oneTrackWith("[1.5,0.0,-2.0]", "[1e999,0.0,-2.0]"), "bad_json");
        rejects(oneTrackWith("[1.5,0.0,-2.0]", "[\"NaN\",0.0,-2.0]"), "bad_field");
    }

    @Test
    void rejectsOffsetBeyond34() {
        rejects(oneTrackWith("[1.5,0.0,-2.0]", "[34.5,0.0,0.0]"), "bad_field");
        rejects(oneTrackWith("[1.5,0.0,-2.0]", "[25.0,0.0,25.0]"), "bad_field");
        assertDoesNotThrow(() -> RiffSongFile.read(oneTrackWith("[1.5,0.0,-2.0]", "[34.0,0.0,0.0]")));
        rejects(oneTrackWith("[1.5,0.0,-2.0]", "[1.5,0.0]"), "bad_field");
        rejects(oneTrackWith("[1.5,0.0,-2.0]", "[1.5,0.0,0.0,0.0]"), "bad_field");
    }

    @Test
    void rejectsOpusLongerThanSamples() {
        // 2 帧 × 960 = 1920 > 100 + 312（预跳过）+ 960
        rejects(oneTrackWith("\"samples\":1920", "\"samples\":100"), "opus_too_long");
        // 648 + 312 + 960 = 1920：刚好可以
        assertDoesNotThrow(() -> RiffSongFile.read(oneTrackWith("\"samples\":1920", "\"samples\":648")));
    }

    /** Opus 头：RCTK + 版本 2 + 预跳过 312 + 帧数 count，后面接 frameBytes 个 0 字节（= frameBytes/2 个零长帧）。 */
    static byte[] opusHeader(int count, int frameBytes) {
        byte[] b = new byte[13 + frameBytes];
        b[0] = 'R'; b[1] = 'C'; b[2] = 'T'; b[3] = 'K'; b[4] = 2;
        b[7] = 0x01; b[8] = 0x38;   // 312
        b[9] = (byte) (count >>> 24); b[10] = (byte) (count >>> 16); b[11] = (byte) (count >>> 8); b[12] = (byte) count;
        return b;
    }

    static byte[] withOpus(byte[] opus) {
        return assemble(1, List.of(Section.json(songJson(trackJson(""))),
                new Section(RiffSongFile.TRACK_OPUS, opus),
                new Section(RiffSongFile.TRACK_TIMELINE, timeline(0)),
                new Section(RiffSongFile.TRACK_SKIN, new byte[0])));
    }

    /** I1：帧数先和声明的采样数比，再交给 decode 分配帧；否则 64 MiB 的零长帧能逼出约 0.8 GB 分配。 */
    @Test
    void opusFrameCountCheckedBeforeDecode() throws IOException {
        RiffSongFile.read(golden());   // 预热
        // 帧数巨大、帧数据却没有：只有在 decode 之前比帧数才会得到 opus_too_long（decode 会说 bad_opus）
        rejects(withOpus(opusHeader(Integer.MAX_VALUE, 0)), "opus_too_long");
        rejects(withOpus(opusHeader(1_000_000, 4)), "opus_too_long");
        // 大量零长帧：快速拒绝，不逐帧分配
        byte[] f = withOpus(opusHeader(4_000_000, 8_000_000));
        long t0 = System.nanoTime();
        rejects(f, "opus_too_long");
        assertTrue(System.nanoTime() - t0 < 200_000_000L, "必须在逐帧分配前拒绝");
        // 2 帧刚好合法（1920 采样）仍然通过；头不完整仍是 bad_opus
        assertDoesNotThrow(() -> RiffSongFile.read(withOpus(opusHeader(2, 4))));
        rejects(withOpus(new byte[]{'R', 'C', 'T', 'K', 2, 0}), "bad_opus");
    }

    @Test
    void rejectsBadOpusAndTimeline() {
        rejects(assemble(1, List.of(Section.json(songJson(trackJson(""))),
                new Section(RiffSongFile.TRACK_OPUS, new byte[]{1, 2, 3}),
                new Section(RiffSongFile.TRACK_TIMELINE, timeline(0)),
                new Section(RiffSongFile.TRACK_SKIN, new byte[0]))), "bad_opus");
        rejects(assemble(1, List.of(Section.json(songJson(trackJson(""))),
                new Section(RiffSongFile.TRACK_OPUS, opus(2)),
                new Section(RiffSongFile.TRACK_TIMELINE, new byte[]{9, 9}),
                new Section(RiffSongFile.TRACK_SKIN, new byte[0]))), "bad_timeline");
        rejects(assemble(1, List.of(Section.json(songJson(trackJson(""))),
                new Section(RiffSongFile.TRACK_OPUS, opus(2)),
                new Section(RiffSongFile.TRACK_TIMELINE, new byte[SongPayloads.MAX_TIMELINE_BYTES + 1]),
                new Section(RiffSongFile.TRACK_SKIN, new byte[0]))), "bad_timeline");
    }

    /** F19：后面 Song / TrackMeta / SongState 构造会抛 IllegalArgumentException 的值，读时就拒绝。 */
    @Test
    void rejectsOutOfRangeFields() {
        String song = songJson(trackJson(""));
        String[][] songCases = {
                {"\"format\":1", "\"format\":2"},
                {"\"bpm\":120", "\"bpm\":39"},
                {"\"bpm\":120", "\"bpm\":241"},
                {"\"bpm\":120", "\"bpm\":1.5"},
                {"\"bpm\":120", "\"bpm\":99999999999"},
                {"\"bars\":4", "\"bars\":0"},
                {"\"bars\":4", "\"bars\":33"},
                {"\"deskFacing\":\"north\"", "\"deskFacing\":\"up\""},
                {"\"deskFacing\":\"north\"", "\"deskFacing\":\"sideways\""},
                {"\"metronome\":true", "\"metronome\":1"},
                {"\"name\":\"X\"", "\"name\":7"},
                {"\"tracks\":[", "\"tracks\":{\"a\":["},
        };
        for (String[] c : songCases) {
            assertTrue(song.contains(c[0]), c[0]);
            RiffSongException e = rejects(fileWithJson(song.replace(c[0], c[1]), 1));
            assertTrue(e.problem().key().equals("bad_field") || e.problem().key().equals("bad_json"),
                    c[1] + " -> " + e.problem());
        }
        String[][] trackCases = {
                {"\"samples\":1920", "\"samples\":0"},
                {"\"samples\":1920", "\"samples\":" + (SongPayloads.MAX_SAMPLES + 1)},
                {"\"volume\":0.8", "\"volume\":1e300"},
                {"\"yaw\":180.0", "\"yaw\":1e300"},
                {"\"yaw\":180.0", "\"yaw\":-1e39"},
                {"\"strapColor\":14", "\"strapColor\":16"},
                {"\"strapColor\":14", "\"strapColor\":-2"},
                {"\"color\":3355596", "\"color\":-1"},
                {"\"color\":3355596", "\"color\":16777216"},
                {"\"strung\":true", "\"strung\":null"},
                {"\"recorderName\":\"Kai\"", "\"recorderName\":null"},
                {"\"offset\":[1.5,0.0,-2.0]", "\"offset\":1.5"},
        };
        for (String[] c : trackCases) {
            RiffSongException e = rejects(oneTrackWith(c[0], c[1]));
            assertTrue(e.problem().key().equals("bad_field") || e.problem().key().equals("bad_json"),
                    c[1] + " -> " + e.problem());
        }
    }

    @Test
    void clampsVolume() throws IOException {
        assertEquals(1f, RiffSongFile.read(oneTrackWith("\"volume\":0.8", "\"volume\":7")).tracks().get(0).meta().volume());
        assertEquals(0f, RiffSongFile.read(oneTrackWith("\"volume\":0.8", "\"volume\":-3")).tracks().get(0).meta().volume());
    }

    @Test
    void sanitizesNames() throws IOException {
        String evil = "§cEvil" + "x".repeat(60);
        RiffSong s = RiffSongFile.read(fileWithJson(songJson(trackJson("")).replace("\"name\":\"X\"",
                "\"name\":\"" + evil + "\""), 1));
        assertEquals("Evil" + "x".repeat(44), s.name());
        assertEquals(48, s.name().length());
        RiffSong r = RiffSongFile.read(oneTrackWith("\"recorderName\":\"Kai\"",
                "\"recorderName\":\"§4../../" + "y".repeat(30) + "\""));
        assertEquals("../../" + "y".repeat(10), r.tracks().get(0).meta().recorderName());
        assertEquals(RiffSongFile.recorderUuid("../../" + "y".repeat(10)), r.tracks().get(0).meta().recorder());
    }

    @Test
    void dropsBadGuitarId() throws IOException {
        String[] bad = {"../../x", "riffcraft:../x", "/etc/passwd", "riffcraft:/abs", "x", "Riffcraft:Upper",
                "a:b:c", "riffcraft:" + "g".repeat(60), "riffcraft:a\\\\b"};
        for (String g : bad) {
            RiffSong s = RiffSongFile.read(oneTrackWith("\"guitarId\":\"riffcraft:test_guitar\"",
                    "\"guitarId\":\"" + g + "\""));
            assertEquals("", s.tracks().get(0).meta().guitarId(), g);
        }
        RiffSong ok = RiffSongFile.read(oneTrackWith("\"guitarId\":\"riffcraft:test_guitar\"",
                "\"guitarId\":\"addon_mod:guitars/strat.v2\""));
        assertEquals("addon_mod:guitars/strat.v2", ok.tracks().get(0).meta().guitarId());
    }

    // ───────────── 服务器上限 ─────────────

    static RiffSong withTracks(int bpm, int bars, List<RiffSong.Track> t) {
        return new RiffSong("x", bpm, bars, true, Direction.NORTH, t);
    }

    static List<String> keys(RiffSong s) {
        return RiffSongFile.check(s, SongLimits.DEFAULTS).stream().map(RiffSongFile.Problem::key).toList();
    }

    @Test
    void checkReportsLimits() {
        RiffSong.Track t = small().tracks().get(0);
        assertEquals(List.of(), keys(small()));
        assertEquals(List.of("track_limit"), keys(withTracks(120, 4, Collections.nCopies(9, t))));
        assertEquals(List.of(), keys(withTracks(120, 4, Collections.nCopies(8, t))));

        TrackMeta m = t.meta();
        TrackMeta long61 = new TrackMeta(m.id(), m.recorder(), m.recorderName(), m.sha256(), m.bytes(), 61 * 48000,
                m.volume(), m.muted(), m.solo(), m.offset(), m.yaw(), m.guitarId(), m.color(), m.strapColor(),
                m.strung(), m.skinPng(), "", m.slimArms());
        assertEquals(List.of("track_too_long"),
                keys(withTracks(120, 4, List.of(new RiffSong.Track(long61, t.opus(), t.timeline())))));

        // 40 BPM × 32 小节 = 192 秒 > 60
        assertEquals(List.of("loop_too_long"), keys(withTracks(40, 32, List.of(t))));

        byte[] big = new byte[SongLimits.DEFAULTS.maxBytesPerSong() + 1 - t.timeline().length];
        assertEquals(List.of("song_size"), keys(withTracks(120, 4, List.of(new RiffSong.Track(m, big, t.timeline())))));
        byte[] fits = new byte[SongLimits.DEFAULTS.maxBytesPerSong() - t.timeline().length];
        assertEquals(List.of(), keys(withTracks(120, 4, List.of(new RiffSong.Track(m, fits, t.timeline())))));
    }

    // ───────────── 模糊测试 ─────────────

    /** golden 里每个段长度字段的位置。 */
    static List<Integer> lengthFieldOffsets(byte[] f) {
        List<Integer> r = new ArrayList<>();
        int p = 6;
        while (p + 5 <= f.length) {
            r.add(p + 1);
            int len = ((f[p + 1] & 0xFF) << 24) | ((f[p + 2] & 0xFF) << 16) | ((f[p + 3] & 0xFF) << 8) | (f[p + 4] & 0xFF);
            p += 5 + len;
        }
        return r;
    }

    @Test
    void fuzzOnlyThrowsRiffSongException() throws IOException {
        byte[] golden = golden();
        List<Integer> lens = lengthFieldOffsets(golden);
        assertEquals(7, lens.size(), "1 个 JSON 段 + 2 轨 × 3 段");
        Random rnd = new Random(20261213L);
        long t0 = System.nanoTime();
        int accepted = 0;
        for (int i = 0; i < 10_000; i++) {
            byte[] f = golden.clone();
            int ops = 1 + rnd.nextInt(3);
            for (int k = 0; k < ops; k++) {
                switch (rnd.nextInt(4)) {
                    case 0 -> {   // 翻位
                        if (f.length > 0) {
                            int p = rnd.nextInt(f.length);
                            f[p] ^= (byte) (1 << rnd.nextInt(8));
                        }
                    }
                    case 1 -> f = Arrays.copyOf(f, rnd.nextInt(f.length + 1));   // 截断
                    case 2 -> {   // 插入 1～16 个随机字节
                        int p = rnd.nextInt(f.length + 1);
                        byte[] ins = new byte[1 + rnd.nextInt(16)];
                        rnd.nextBytes(ins);
                        byte[] g = new byte[f.length + ins.length];
                        System.arraycopy(f, 0, g, 0, p);
                        System.arraycopy(ins, 0, g, p, ins.length);
                        System.arraycopy(f, p, g, p + ins.length, f.length - p);
                        f = g;
                    }
                    default -> {   // 把某个长度字段改成随机 u32
                        int p = lens.get(rnd.nextInt(lens.size()));
                        if (p + 4 <= f.length) {
                            int v = rnd.nextInt();
                            f[p] = (byte) (v >>> 24); f[p + 1] = (byte) (v >>> 16);
                            f[p + 2] = (byte) (v >>> 8); f[p + 3] = (byte) v;
                        }
                    }
                }
            }
            try {
                RiffSongFile.read(f);
                accepted++;
            } catch (RiffSongException expected) {
                // 正常；但 bad_file 是 read 的兜底，出现就说明有一种情况漏了具体原因
                if (expected.problem().key().equals("bad_file")) fail("iteration " + i + " hit fallback", expected.getCause());
            } catch (Throwable t) {
                fail("iteration " + i + " threw " + t, t);
            }
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms < 10_000, "fuzz took " + ms + " ms");
        assertTrue(accepted < 10_000, "变异应该大多被拒绝");
    }

    // ───────────── §19：制作信息与标签颜色（v1 里的可选字段） ─────────────

    static RiffSong withExtras(Credits c, net.minecraft.world.item.DyeColor label) {
        RiffSong s = small();
        return new RiffSong(s.name(), s.bpm(), s.bars(), s.metronome(), s.deskFacing(), s.tracks(), c, label);
    }

    @Test
    void creditsAndLabelColorRoundTrip() throws IOException {
        Credits c = new Credits("Kessoku Band", "Seika", "first take");
        byte[] f = RiffSongFile.write(withExtras(c, net.minecraft.world.item.DyeColor.LIGHT_BLUE));
        // 文件里是染料名（调色板以后改了也认得），不是 RGB
        assertTrue(new String(f, StandardCharsets.UTF_8).contains("\"labelColor\":\"light_blue\""));
        RiffSong out = RiffSongFile.read(f);
        assertEquals(c, out.credits());
        assertEquals(net.minecraft.world.item.DyeColor.LIGHT_BLUE, out.labelColor());
        // 默认值不写进文件（旧文件、golden 保持逐字节不变）
        String json = new String(RiffSongFile.write(small()), StandardCharsets.UTF_8);
        assertFalse(json.contains("credits"));
        assertFalse(json.contains("labelColor"));
    }

    @Test
    void oldFileWithoutExtrasReadsDefaults() throws IOException {
        RiffSong s = RiffSongFile.read(golden());
        assertEquals(Credits.EMPTY, s.credits());
        assertEquals(net.minecraft.world.item.DyeColor.RED, s.labelColor());
    }

    @Test
    void rejectsBadLabelColor() {
        String t = trackJson("");
        RiffSongException e = rejects(fileWithJson(songJson(t).replace("\"metronome\":true",
                "\"metronome\":true,\"labelColor\":\"ultraviolet\""), 1));
        assertEquals("bad_label_color", e.problem().key());
        assertEquals("ultraviolet", e.problem().arg());
        rejects(fileWithJson(songJson(t).replace("\"metronome\":true", "\"metronome\":true,\"labelColor\":\"RED\""), 1),
                "bad_label_color");
        rejects(fileWithJson(songJson(t).replace("\"metronome\":true", "\"metronome\":true,\"labelColor\":3949738"), 1),
                "bad_field");
    }

    @Test
    void creditsStrictAndSanitized() throws IOException {
        String t = trackJson("");
        String good = "\"credits\":{\"artist\":\"§c" + "a".repeat(40) + "\",\"producer\":\"P\",\"notes\":\"N\"}";
        RiffSong s = RiffSongFile.read(fileWithJson(songJson(t).replace("\"metronome\":true", "\"metronome\":true," + good), 1));
        assertEquals(new Credits("a".repeat(32), "P", "N"), s.credits());
        rejects(fileWithJson(songJson(t).replace("\"metronome\":true",
                "\"metronome\":true,\"credits\":{\"artist\":\"A\",\"producer\":\"P\"}"), 1), "missing_field");
        rejects(fileWithJson(songJson(t).replace("\"metronome\":true",
                "\"metronome\":true,\"credits\":{\"artist\":\"A\",\"producer\":\"P\",\"notes\":\"N\",\"x\":1}"), 1),
                "unknown_field");
        rejects(fileWithJson(songJson(t).replace("\"metronome\":true", "\"metronome\":true,\"credits\":7"), 1), "bad_field");
    }
}
