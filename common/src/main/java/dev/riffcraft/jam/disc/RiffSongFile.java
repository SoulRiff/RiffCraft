package dev.riffcraft.jam.disc;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.OpusTrackFile;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * .riffsong v1 文件的读写（纯 Java，客户端和服务器共用同一份代码）。
 * <p><b>格式</b>：魔数 "RSNG" + u16 版本（= {@link #VERSION}），之后是若干段，每段为 u8 种类 + u32 长度 + 数据，全部大端。
 * 段的顺序固定：{@link #SONG_JSON}，然后每轨依次 {@link #TRACK_OPUS}、{@link #TRACK_TIMELINE}、{@link #TRACK_SKIN}（皮肤可为 0 字节）。
 * 段的种类或顺序不对、少段、多出尾巴字节都拒绝。
 * <p><b>JSON</b>（严格模式）：只含公开子集 {@code format, name, bpm, bars, metronome, deskFacing, tracks[]}；
 * 每轨 {@code recorderName, samples, volume, muted, solo, offset[3], yaw, guitarId, color, strapColor, strung, slimArms}。
 * 另有两个可选字段（§19）：{@code credits {artist, producer, notes}}（三个都要有）和 {@code labelColor}
 * （染料名，如 "light_blue"，不认识的名字 bad_label_color；存名字不存 RGB，调色板以后再调也不影响已导出的文件）；写时只在不是默认值时写，没有这两个字段的旧文件照样能读。
 * 缺字段、重复字段、未知字段都拒绝。文件不带录音者 UUID，也不带 GameProfile 的 textures 属性（里面有 profileId，隐私）；
 * 皮肤只存 PNG 和纤细手臂标记。
 * <p><b>{@link #read} 的约定</b>：社区文件不可信。所有长度先和剩余字节、该段上限比较再分配；
 * 之后会变成 {@code Song} / {@code TrackMeta} / {@code SongState} 的值，凡是那些构造或编解码会拒绝的，读时就拒绝；
 * 除了 {@link RiffSongException} 不抛任何别的异常。服务器上限另由 {@link #check} 检查。
 */
public final class RiffSongFile {
    public static final int VERSION = 1;
    /** JSON 段上限（128 KiB）。 */
    public static final int MAX_JSON = 131072;
    /** 整个文件的硬上限（不看服务器设置）。 */
    public static final int HARD_MAX_FILE = SongPayloads.MAX_TOTAL_HARD;

    /** 段种类。 */
    public static final int SONG_JSON = 1, TRACK_OPUS = 2, TRACK_TIMELINE = 3, TRACK_SKIN = 4;

    private static final byte[] MAGIC = {'R', 'S', 'N', 'G'};
    private static final int HEADER_BYTES = 6, SECTION_HEADER_BYTES = 5;
    /** 一帧 Opus（20 ms @ 48 kHz）的采样数。 */
    private static final int FRAME_SAMPLES = 960;
    /** OpusTrackFile 头：魔数 4 + 版本 1 + 预跳过 i32 + 帧数 i32。 */
    private static final int OPUS_HEADER_BYTES = 13;
    private static final String LANG_PREFIX = "riffcraft.riffsong.error.";
    /** 吉他 id：命名空间 + 路径，路径按 / 分段、不能以 / 开头或结尾、不能有空段；另外整串不能含 ".."（见 cleanGuitarId）。 */
    private static final Pattern GUITAR_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_.-]+(/[a-z0-9_.-]+)*");

    private static final List<String> SONG_FIELDS = List.of("format", "name", "bpm", "bars", "metronome", "deskFacing", "tracks");
    private static final List<String> CREDIT_FIELDS = List.of("artist", "producer", "notes");
    private static final List<String> TRACK_FIELDS = List.of("recorderName", "samples", "volume", "muted", "solo",
            "offset", "yaw", "guitarId", "color", "strapColor", "strung", "slimArms");

    private RiffSongFile() {
    }

    /** 一个问题：key 是短名（如 {@code truncated}），{@link #langKey()} 是对应的语言键；arg 是给文字填的参数，可为 ""。 */
    public record Problem(String key, String arg) {
        public Problem {
            arg = arg == null ? "" : arg;
        }

        public String langKey() { return LANG_PREFIX + key; }
    }

    /** 文件不带录音者 UUID（隐私），读时由名字派生，同名的录音者在任何服务器上得到同一个 UUID。 */
    public static UUID recorderUuid(String name) {
        return UUID.nameUUIDFromBytes(("riffsong:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /** 按这组服务器上限，一个合格文件最大可能多少字节（音频上限 + 每轨皮肤和段头 + JSON + 文件头），不超过硬上限。 */
    public static int maxFileBytes(SongLimits l) {
        long n = (long) l.maxBytesPerSong() + (long) l.maxTracks() * (SongPayloads.MAX_SKIN_PNG + 64) + MAX_JSON + 64;
        return (int) Math.min(n, HARD_MAX_FILE);
    }

    // ───────────── 写 ─────────────

    /** 写成文件字节。只写公开字段：不写音轨 id、录音者 UUID、sha256、skinTextures。 */
    public static byte[] write(RiffSong s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(MAGIC);
        out.write(VERSION >>> 8);
        out.write(VERSION);
        writeSection(out, SONG_JSON, json(s));
        for (RiffSong.Track t : s.tracks()) {
            writeSection(out, TRACK_OPUS, t.opus());
            writeSection(out, TRACK_TIMELINE, t.timeline());
            writeSection(out, TRACK_SKIN, t.meta().skinPng());
        }
        return out.toByteArray();
    }

    private static void writeSection(ByteArrayOutputStream out, int kind, byte[] data) {
        out.write(kind);
        int n = data.length;
        out.write(n >>> 24); out.write(n >>> 16); out.write(n >>> 8); out.write(n);
        out.writeBytes(data);
    }

    /** 紧凑 JSON，字段顺序固定（golden 文件靠它逐字节一致）。 */
    private static byte[] json(RiffSong s) {
        StringWriter sw = new StringWriter();
        try (JsonWriter w = new JsonWriter(sw)) {
            w.beginObject();
            w.name("format").value(VERSION);
            w.name("name").value(s.name());
            w.name("bpm").value(s.bpm());
            w.name("bars").value(s.bars());
            w.name("metronome").value(s.metronome());
            w.name("deskFacing").value(s.deskFacing().getSerializedName());
            w.name("tracks").beginArray();
            for (RiffSong.Track t : s.tracks()) {
                TrackMeta m = t.meta();
                w.beginObject();
                w.name("recorderName").value(m.recorderName());
                w.name("samples").value(m.samples());
                w.name("volume").value((Number) m.volume());   // 按 float 的十进制写（0.8 而不是 0.800000011920929）
                w.name("muted").value(m.muted());
                w.name("solo").value(m.solo());
                w.name("offset").beginArray().value(m.offset().x).value(m.offset().y).value(m.offset().z).endArray();
                w.name("yaw").value((Number) m.yaw());
                w.name("guitarId").value(m.guitarId());
                w.name("color").value(m.color());
                w.name("strapColor").value(m.strapColor());
                w.name("strung").value(m.strung());
                w.name("slimArms").value(m.slimArms());
                w.endObject();
            }
            w.endArray();
            if (!s.credits().isEmpty()) {   // 可选字段只在不是默认值时写：没有它们的文件逐字节不变
                Credits c = s.credits();
                w.name("credits").beginObject();
                w.name("artist").value(c.artist());
                w.name("producer").value(c.producer());
                w.name("notes").value(c.notes());
                w.endObject();
            }
            if (s.labelColor() != LabelColors.DEFAULT) w.name("labelColor").value(s.labelColor().getSerializedName());
            w.endObject();
        } catch (IOException e) {
            throw new UncheckedIOException(e);   // StringWriter 不会抛
        }
        return sw.toString().getBytes(StandardCharsets.UTF_8);
    }

    // ───────────── 读 ─────────────

    /** 严格解析：只做格式层面的检查和硬上限（服务器上限见 {@link #check}）。只抛 {@link RiffSongException}。 */
    public static RiffSong read(byte[] b) throws RiffSongException {
        try {
            return parse(b);
        } catch (RiffSongException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // 保险：下面的每一步都应自己给出原因，走到这里说明漏了一种情况，也只能以 RiffSongException 出去
            throw new RiffSongException(new Problem("bad_file", ""), e);
        }
    }

    private static RiffSong parse(byte[] b) throws IOException {
        if (b.length > HARD_MAX_FILE) throw fail("file_too_large", String.valueOf(b.length));
        if (b.length < HEADER_BYTES) throw fail("truncated", "");
        for (int i = 0; i < MAGIC.length; i++) if (b[i] != MAGIC[i]) throw fail("bad_magic", "");
        int version = ((b[4] & 0xFF) << 8) | (b[5] & 0xFF);
        if (version != VERSION) throw fail("unsupported_version", String.valueOf(version));

        Cursor c = new Cursor(b, HEADER_BYTES);
        Header h = parseJson(c.section(SONG_JSON, MAX_JSON, "json_too_large"));
        List<RiffSong.Track> tracks = new ArrayList<>(h.tracks.size());   // 轨数已在 JSON 里和上限比较过
        for (int i = 0; i < h.tracks.size(); i++) {
            String n = String.valueOf(i + 1);
            TrackJson t = h.tracks.get(i);
            byte[] opus = c.section(TRACK_OPUS, HARD_MAX_FILE, "file_too_large");
            byte[] timeline = c.section(TRACK_TIMELINE, SongPayloads.MAX_TIMELINE_BYTES, "bad_timeline");
            byte[] skin = c.section(TRACK_SKIN, SongPayloads.MAX_SKIN_PNG, "bad_skin");
            // 先从 Opus 头读预跳过和帧数，和声明的采样数比，再交给 decode：decode 只用"帧数 ≤ 段长 / 2"卡分配，
            // 64 MiB 的零长帧能逼出约 3300 万个数组。这里比过之后帧数 ≤ (MAX_SAMPLES + 预跳过 + 960) / 960 ≈ 3 万。
            if (opus.length < OPUS_HEADER_BYTES) throw fail("bad_opus", n);
            int preSkip = readInt(opus, 5), frames = readInt(opus, 9);
            if (preSkip < 0 || preSkip > OpusTrackFile.MAX_PRE_SKIP || frames < 0) throw fail("bad_opus", n);
            // 音频不能比声明的采样数长（允许编码器延迟 + 最后一帧不满）
            if ((long) frames * FRAME_SAMPLES > (long) t.samples + preSkip + FRAME_SAMPLES) {
                throw fail("opus_too_long", n);
            }
            try {
                OpusTrackFile.decode(opus);   // 魔数、版本、逐帧长度、尾巴
            } catch (IOException e) {
                throw fail("bad_opus", n, e);
            }
            try {
                Timeline.decode(timeline);
            } catch (IOException e) {
                throw fail("bad_timeline", n, e);
            }
            if (!SongService.skinOk(skin)) throw fail("bad_skin", n);
            byte[] all = new byte[opus.length + timeline.length];
            System.arraycopy(opus, 0, all, 0, opus.length);
            System.arraycopy(timeline, 0, all, opus.length, timeline.length);
            TrackMeta meta = new TrackMeta(UUID.randomUUID(), recorderUuid(t.recorderName), t.recorderName,
                    ChunkAssembler.sha256Hex(all), all.length, t.samples, t.volume, t.muted, t.solo, t.offset, t.yaw,
                    t.guitarId, t.color, t.strapColor, t.strung, skin, "", t.slimArms);
            tracks.add(new RiffSong.Track(meta, opus, timeline));
        }
        if (c.pos != b.length) throw fail("trailing_bytes", String.valueOf(b.length - c.pos));
        return new RiffSong(h.name, h.bpm, h.bars, h.metronome, h.deskFacing, tracks, h.credits, h.labelColor);
    }

    /** 顺序读段。 */
    private static final class Cursor {
        final byte[] b;
        int pos;

        Cursor(byte[] b, int pos) {
            this.b = b;
            this.pos = pos;
        }

        /** 读一段：先比种类，长度先和剩余字节比（truncated），再和该段上限比（tooLargeKey），最后才分配。 */
        byte[] section(int kind, int cap, String tooLargeKey) throws RiffSongException {
            if (b.length - pos < SECTION_HEADER_BYTES) throw fail("truncated", "");
            int k = b[pos] & 0xFF;
            if (k != kind) throw fail("bad_section", String.valueOf(k));
            long len = ((long) (b[pos + 1] & 0xFF) << 24) | ((b[pos + 2] & 0xFF) << 16) | ((b[pos + 3] & 0xFF) << 8)
                    | (b[pos + 4] & 0xFF);
            int start = pos + SECTION_HEADER_BYTES;
            if (len > b.length - start) throw fail("truncated", "");
            if (len > cap) throw fail(tooLargeKey, String.valueOf(len));
            pos = start + (int) len;
            byte[] out = new byte[(int) len];
            System.arraycopy(b, start, out, 0, (int) len);
            return out;
        }
    }

    // ───────────── JSON ─────────────

    private record Header(String name, int bpm, int bars, boolean metronome, Direction deskFacing, List<TrackJson> tracks,
                          Credits credits, net.minecraft.world.item.DyeColor labelColor) {}

    private record TrackJson(String recorderName, int samples, float volume, boolean muted, boolean solo, Vec3 offset,
                             float yaw, String guitarId, int color, int strapColor, boolean strung, boolean slimArms) {}

    private static Header parseJson(byte[] bytes) throws RiffSongException {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw fail("bad_json", "utf-8", e);
        }
        JsonReader r = new JsonReader(new StringReader(text));
        r.setLenient(false);
        try {
            expect(r, JsonToken.BEGIN_OBJECT, "");
            Set<String> seen = new HashSet<>();
            String name = null;
            int bpm = 0, bars = 0;
            boolean metronome = false;
            Direction facing = null;
            List<TrackJson> tracks = null;
            Credits credits = Credits.EMPTY;
            net.minecraft.world.item.DyeColor labelColor = LabelColors.DEFAULT;
            r.beginObject();
            while (r.hasNext()) {
                String k = field(r, seen);
                switch (k) {
                    case "format" -> {
                        if (readInt(r, k) != VERSION) throw fail("bad_field", k);
                    }
                    case "name" -> name = SongService.sanitize(readString(r, k), SongPayloads.MAX_NAME);
                    case "bpm" -> bpm = readInt(r, k, SongLimits.MIN_BPM, SongLimits.MAX_BPM);
                    case "bars" -> bars = readInt(r, k, SongLimits.MIN_BARS, SongLimits.MAX_BARS);
                    case "metronome" -> metronome = readBool(r, k);
                    case "deskFacing" -> facing = horizontal(readString(r, k));
                    case "tracks" -> tracks = readTracks(r);
                    case "credits" -> credits = readCredits(r);
                    case "labelColor" -> {
                        String dye = readString(r, k);
                        labelColor = net.minecraft.world.item.DyeColor.byName(dye, null);
                        if (labelColor == null) throw fail("bad_label_color", dye);
                    }
                    default -> throw fail("unknown_field", k);
                }
            }
            r.endObject();
            missing(seen, SONG_FIELDS);
            if (r.peek() != JsonToken.END_DOCUMENT) throw fail("bad_json", "");
            return new Header(name, bpm, bars, metronome, facing, tracks, credits, labelColor);
        } catch (RiffSongException e) {
            throw e;
        } catch (IOException | IllegalStateException e) {
            // MalformedJsonException / EOFException：语法错、宽松语法、NaN / 无穷大、截断
            throw fail("bad_json", "", e);
        }
    }

    /** 制作信息：三个字段都要有，不认识的字段拒绝；读出后截断、过滤格式码。 */
    private static Credits readCredits(JsonReader r) throws IOException {
        expect(r, JsonToken.BEGIN_OBJECT, "credits");
        Set<String> seen = new HashSet<>();
        String artist = "", producer = "", notes = "";
        r.beginObject();
        while (r.hasNext()) {
            String k = field(r, seen);
            switch (k) {
                case "artist" -> artist = readString(r, k);
                case "producer" -> producer = readString(r, k);
                case "notes" -> notes = readString(r, k);
                default -> throw fail("unknown_field", k);
            }
        }
        r.endObject();
        missing(seen, CREDIT_FIELDS);
        return new Credits(artist, producer, notes).sanitize();
    }

    private static List<TrackJson> readTracks(JsonReader r) throws IOException {
        expect(r, JsonToken.BEGIN_ARRAY, "tracks");
        List<TrackJson> out = new ArrayList<>();
        r.beginArray();
        while (r.hasNext()) {
            // 先比上限再读下一条，恶意文件不能让列表无限长
            if (out.size() >= SongPayloads.MAX_TRACKS) throw fail("too_many_tracks", String.valueOf(SongPayloads.MAX_TRACKS));
            out.add(readTrack(r));
        }
        r.endArray();
        return out;
    }

    private static TrackJson readTrack(JsonReader r) throws IOException {
        expect(r, JsonToken.BEGIN_OBJECT, "tracks");
        Set<String> seen = new HashSet<>();
        String name = null, guitar = null;
        int samples = 0, color = 0, strap = -1;
        float volume = 0, yaw = 0;
        boolean muted = false, solo = false, strung = false, slim = false;
        Vec3 offset = null;
        r.beginObject();
        while (r.hasNext()) {
            String k = field(r, seen);
            switch (k) {
                case "recorderName" -> name = SongService.sanitize(readString(r, k), SongPayloads.MAX_PLAYER_NAME);
                case "samples" -> samples = readInt(r, k, 1, SongPayloads.MAX_SAMPLES);
                case "volume" -> volume = Math.max(0f, Math.min(1f, readFiniteFloat(r, k)));
                case "muted" -> muted = readBool(r, k);
                case "solo" -> solo = readBool(r, k);
                case "offset" -> offset = readOffset(r, k);
                case "yaw" -> yaw = readFiniteFloat(r, k);
                case "guitarId" -> guitar = cleanGuitarId(readString(r, k));
                case "color" -> color = readInt(r, k, 0, 0xFFFFFF);
                case "strapColor" -> strap = readInt(r, k, -1, 15);
                case "strung" -> strung = readBool(r, k);
                case "slimArms" -> slim = readBool(r, k);
                default -> throw fail("unknown_field", k);
            }
        }
        r.endObject();
        missing(seen, TRACK_FIELDS);
        return new TrackJson(name, samples, volume, muted, solo, offset, yaw, guitar, color, strap, strung, slim);
    }

    /** 读字段名，重复的拒绝。 */
    private static String field(JsonReader r, Set<String> seen) throws IOException {
        String k = r.nextName();
        if (!seen.add(k)) throw fail("duplicate_field", k);
        return k;
    }

    private static void missing(Set<String> seen, List<String> required) throws RiffSongException {
        for (String f : required) if (!seen.contains(f)) throw fail("missing_field", f);
    }

    /** 类型必须完全对上：严格模式下 Gson 仍会把 "120" 当数字、把 7 当字符串读，这里先看记号。 */
    private static void expect(JsonReader r, JsonToken t, String field) throws IOException {
        if (r.peek() != t) throw fail(field.isEmpty() ? "bad_json" : "bad_field", field);
    }

    private static int readInt(JsonReader r, String f) throws IOException {
        expect(r, JsonToken.NUMBER, f);
        try {
            return r.nextInt();   // 小数、超出 int 范围都抛 NumberFormatException
        } catch (NumberFormatException e) {
            throw fail("bad_field", f, e);
        }
    }

    private static int readInt(JsonReader r, String f, int min, int max) throws IOException {
        int v = readInt(r, f);
        if (v < min || v > max) throw fail("bad_field", f);
        return v;
    }

    /** 严格模式下 NaN / 无穷大在 nextDouble 里就被拒（bad_json）；这里再拦住转成 float 后溢出成无穷大的（如 1e300）。 */
    private static double readDouble(JsonReader r, String f) throws IOException {
        expect(r, JsonToken.NUMBER, f);
        double v = r.nextDouble();
        if (!Double.isFinite(v)) throw fail("bad_field", f);
        return v;
    }

    private static float readFiniteFloat(JsonReader r, String f) throws IOException {
        float v = (float) readDouble(r, f);
        if (!Float.isFinite(v)) throw fail("bad_field", f);
        return v;
    }

    private static boolean readBool(JsonReader r, String f) throws IOException {
        expect(r, JsonToken.BOOLEAN, f);
        return r.nextBoolean();
    }

    private static String readString(JsonReader r, String f) throws IOException {
        expect(r, JsonToken.STRING, f);
        return r.nextString();
    }

    /** 恰好 3 个有限数，长度不超过 {@link SongService#MAX_OFFSET}。 */
    private static Vec3 readOffset(JsonReader r, String f) throws IOException {
        expect(r, JsonToken.BEGIN_ARRAY, f);
        double[] v = new double[3];
        r.beginArray();
        for (int i = 0; i < 3; i++) {
            if (!r.hasNext()) throw fail("bad_field", f);
            v[i] = readDouble(r, f);
        }
        if (r.hasNext()) throw fail("bad_field", f);
        r.endArray();
        Vec3 o = new Vec3(v[0], v[1], v[2]);
        if (o.length() > SongService.MAX_OFFSET) throw fail("bad_field", f);
        return o;
    }

    private static Direction horizontal(String name) throws RiffSongException {
        for (Direction d : Direction.values()) {
            if (d.getAxis().isHorizontal() && d.getSerializedName().equals(name)) return d;
        }
        throw fail("bad_field", "deskFacing");
    }

    /**
     * 吉他 id 不合格就当"没拿琴"（不拒绝整首歌）。1.21.1 的 ResourceLocation 允许路径里有 . 和 /，
     * 所以 "../../x" 能被 tryParse 解析出来；这里另外拒绝 ".."、以 / 开头、空段、大写、超长等"像路径"的写法。
     */
    static String cleanGuitarId(String g) {
        if (g.isEmpty() || g.length() > SongPayloads.MAX_ID_STRING || g.contains("..") || g.startsWith("/")
                || !GUITAR_ID.matcher(g).matches() || ResourceLocation.tryParse(g) == null) return "";
        return g;
    }

    private static int readInt(byte[] b, int p) {
        return ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
    }

    private static RiffSongException fail(String key, String arg) {
        return new RiffSongException(new Problem(key, arg));
    }

    private static RiffSongException fail(String key, String arg, Throwable cause) {
        return new RiffSongException(new Problem(key, arg), cause);
    }

    // ───────────── 服务器上限 ─────────────

    /**
     * 按服务器上限检查（{@link #read} 不看服务器设置）。返回全部问题，空列表表示可以导入。
     * 键：track_limit（轨数）、loop_too_long（这首歌一个 loop 超过每轨秒数）、track_too_long（某轨超过每轨秒数）、song_size（音频总字节）。
     */
    public static List<Problem> check(RiffSong s, SongLimits l) {
        List<Problem> out = new ArrayList<>();
        if (s.tracks().size() > l.maxTracks()) out.add(new Problem("track_limit", String.valueOf(l.maxTracks())));
        long maxSamples = (long) l.maxTrackSeconds() * Song.SAMPLE_RATE;
        // 同 Song.loopSamples()；RiffSong 不校验 bpm，防一手除零
        long loop = (long) s.bars() * 4 * 60 * Song.SAMPLE_RATE / Math.max(1, s.bpm());
        if (loop > maxSamples) out.add(new Problem("loop_too_long", String.valueOf(l.maxTrackSeconds())));
        long total = 0;
        boolean tooLong = false;
        for (RiffSong.Track t : s.tracks()) {
            if (t.meta().samples() > maxSamples) tooLong = true;
            total += t.audioBytes();
        }
        if (tooLong) out.add(new Problem("track_too_long", String.valueOf(l.maxTrackSeconds())));
        if (total > l.maxBytesPerSong()) out.add(new Problem("song_size", String.valueOf(l.maxBytesPerSong())));
        return out;
    }
}
