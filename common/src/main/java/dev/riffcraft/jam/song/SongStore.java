package dev.riffcraft.jam.song;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.riffcraft.RiffCraft;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 歌的磁盘存储：{root}/{歌UUID}/song.json、{音轨ID}.opus、{音轨ID}.timeline；
 * 拆掉录音台的歌移到 {root}/orphaned/{歌UUID}/，超过保留天数后清理。
 * 路径只用 UUID.toString() 拼接；从文件里读出的 id 一律经 {@link #parseId} 校验，畸形的整首歌拒读。
 * 调用方负责线程安全（服务器主线程或单一后台线程）。
 */
public final class SongStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String ORPHANED = "orphaned";
    private static final String SONG_JSON = "song.json";

    /** 把临时文件改名成目标。可注入，测试用它模拟"改名前崩溃"。 */
    @FunctionalInterface
    public interface Mover { void move(Path from, Path to) throws IOException; }

    /** 读 song.json 的文本。可注入，测试用它模拟"读盘偶发失败"。 */
    @FunctionalInterface
    public interface Reader { String read(Path file) throws IOException; }

    /** 默认的原子改名；公开是为了让 jam.disc 的唱片库在暂存目录里复用同一套写法。 */
    public static final Mover ATOMIC_MOVE =
            (from, to) -> Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);

    private final Path root;
    private final Mover mover;
    private final Reader reader;
    /** 只读视图：所有写 / 删 / 移动方法抛 UnsupportedOperationException（唱片快照用，见 {@link #readOnly()}）。 */
    private final boolean readOnly;

    public SongStore(Path root) {
        this(root, ATOMIC_MOVE);
    }

    /** 注入改名实现的构造器；公开是因为 jam.disc.DiscStore 在别的包里用它建暂存库（测试也用它模拟改名前崩溃）。 */
    public SongStore(Path root, Mover mover) {
        this(root, mover, f -> Files.readString(f, StandardCharsets.UTF_8));
    }

    SongStore(Path root, Mover mover, Reader reader) {
        this(root, mover, reader, false);
    }

    private SongStore(Path root, Mover mover, Reader reader, boolean readOnly) {
        this.root = root;
        this.mover = mover;
        this.reader = reader;
        this.readOnly = readOnly;
    }

    /** 同一目录的只读视图：读照常，任何写入都抛 UnsupportedOperationException（唱片快照永不修改）。 */
    public SongStore readOnly() {
        return readOnly ? this : new SongStore(root, mover, reader, true);
    }

    public boolean isReadOnly() { return readOnly; }

    private void checkWritable() {
        if (readOnly) throw new UnsupportedOperationException("read-only song store: " + root);
    }

    /** 严格解析 UUID：长度必须是 36 且是标准格式，防止 "1-1-1-1-1" 之类宽松写法和路径片段。 */
    public static UUID parseId(String s) {
        if (s == null || s.length() != 36) throw new IllegalArgumentException("bad id");
        UUID u;
        try { u = UUID.fromString(s); } catch (IllegalArgumentException e) { throw new IllegalArgumentException("bad id"); }
        if (!u.toString().equals(s.toLowerCase(java.util.Locale.ROOT))) throw new IllegalArgumentException("bad id");
        return u;
    }

    // ---------- song.json ----------

    /** 读歌；读不出（损坏 / 篡改 / 读盘出错）记日志并当作没有。要区分"确实没有"和"暂时读不出"用 {@link #read}。 */
    public Optional<Song> load(UUID id) {
        try {
            return read(id);
        } catch (IOException e) {
            RiffCraft.LOG.warn("Cannot read song {}: {}", id, e.toString());
            return Optional.empty();
        }
    }

    /**
     * 读歌：空 = song.json 确实不存在；文件在但读盘出错、解析失败、id 不符都抛 IOException（调用方别把它当成"没有"，
     * 更不能在这个 id 上另建新歌）。
     */
    public Optional<Song> read(UUID id) throws IOException {
        Path file = songDir(id).resolve(SONG_JSON);
        if (!Files.exists(file)) return Optional.empty();
        try {
            Song s = fromJson(JsonParser.parseString(reader.read(file)).getAsJsonObject());
            if (!s.id().equals(id)) throw new IOException("song id mismatch");
            return Optional.of(s);
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {   // JSON 语法错、字段缺失、畸形 UUID
            throw new IOException("bad song.json: " + e, e);
        }
    }

    /** 原子保存：先写同目录的 .tmp 再改名；任何一步失败，旧文件原样保留，.tmp 被清掉。 */
    public void save(Song song) {
        checkWritable();
        Path dir = songDir(song.id());
        Path tmp = dir.resolve(SONG_JSON + ".tmp");
        try {
            Files.createDirectories(dir);
            Files.writeString(tmp, GSON.toJson(toJson(song)), StandardCharsets.UTF_8);
            mover.move(tmp, dir.resolve(SONG_JSON));
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            deleteQuietly(tmp);
            throw e;
        }
    }

    // ---------- 音轨 / 时间线字节 ----------

    public void writeTrack(UUID song, UUID track, byte[] data) { writeAtomic(song, track + ".opus", data); }
    public byte[] readTrack(UUID song, UUID track) { return read(song, track + ".opus"); }
    public void writeTimeline(UUID song, UUID track, byte[] data) { writeAtomic(song, track + ".timeline", data); }
    public byte[] readTimeline(UUID song, UUID track) { return read(song, track + ".timeline"); }

    /** 删掉一条音轨的两个文件；不存在不算错。 */
    public void deleteTrack(UUID song, UUID track) {
        checkWritable();
        try {
            Files.deleteIfExists(songDir(song).resolve(track + ".opus"));
            Files.deleteIfExists(songDir(song).resolve(track + ".timeline"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void writeAtomic(UUID song, String name, byte[] data) {
        checkWritable();
        Path dir = songDir(song);
        Path tmp = dir.resolve(name + ".tmp");
        try {
            Files.createDirectories(dir);
            Files.write(tmp, data);
            mover.move(tmp, dir.resolve(name));
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new UncheckedIOException(e);
        }
    }

    private byte[] read(UUID song, String name) {
        try {
            return Files.readAllBytes(songDir(song).resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---------- 孤立 / 清理 ----------

    /** 把歌移到 orphaned/；歌不存在则什么也不做。目录修改时间记为孤立时刻。 */
    public void orphan(UUID id) {
        checkWritable();
        Path src = songDir(id);
        if (!Files.isDirectory(src)) return;
        Path dst = root.resolve(ORPHANED).resolve(id.toString());
        try {
            Files.createDirectories(dst.getParent());
            if (Files.exists(dst)) deleteTree(dst);
            Files.move(src, dst);
            Files.setLastModifiedTime(dst, FileTime.from(Instant.now()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 删除孤立超过 songs.orphanDays 天的歌。名字不是 UUID 的杂项不碰。 */
    public void purgeOrphans(Instant now) {
        purgeOrphans(now, SongLimits.fromConfig().orphanDays());
    }

    void purgeOrphans(Instant now, int days) {
        checkWritable();
        Path dir = root.resolve(ORPHANED);
        if (!Files.isDirectory(dir)) return;
        Instant cutoff = now.minus(java.time.Duration.ofDays(days));
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                try {
                    parseId(p.getFileName().toString());
                    if (Files.getLastModifiedTime(p).toInstant().isBefore(cutoff)) deleteTree(p);
                } catch (IllegalArgumentException skip) {
                    // 不是我们建的目录，保留
                } catch (IOException e) {
                    RiffCraft.LOG.warn("Cannot purge orphan {}: {}", p, e.toString());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---------- 内部 ----------

    private Path songDir(UUID id) { return root.resolve(id.toString()); }

    private static void deleteQuietly(Path p) {
        try { Files.deleteIfExists(p); } catch (IOException ignored) { }
    }

    private static void deleteTree(Path p) throws IOException {
        try (Stream<Path> s = Files.walk(p)) {
            for (Path x : (Iterable<Path>) s.sorted(java.util.Comparator.reverseOrder())::iterator) Files.delete(x);
        }
    }

    // ---------- JSON ----------

    private static JsonObject toJson(Song s) {
        JsonObject o = new JsonObject();
        o.addProperty("version", 1);
        o.addProperty("id", s.id().toString());
        o.addProperty("name", s.name());
        o.addProperty("bpm", s.bpm());
        o.addProperty("bars", s.bars());
        o.addProperty("metronome", s.metronome());
        o.addProperty("leader", s.leader().toString());
        JsonArray members = new JsonArray();
        s.members().stream().map(UUID::toString).sorted().forEach(members::add);
        o.add("members", members);
        o.addProperty("startedAtServerMs", s.startedAtServerMs());
        JsonArray tracks = new JsonArray();
        for (TrackMeta t : s.tracks()) tracks.add(toJson(t));
        o.add("tracks", tracks);
        JsonObject credits = new JsonObject();
        credits.addProperty("artist", s.credits().artist());
        credits.addProperty("producer", s.credits().producer());
        credits.addProperty("notes", s.credits().notes());
        o.add("credits", credits);
        return o;
    }

    private static JsonObject toJson(TrackMeta t) {
        JsonObject o = new JsonObject();
        o.addProperty("id", t.id().toString());
        o.addProperty("recorder", t.recorder().toString());
        o.addProperty("recorderName", t.recorderName());
        o.addProperty("sha256", t.sha256());
        o.addProperty("bytes", t.bytes());
        o.addProperty("samples", t.samples());
        o.addProperty("volume", t.volume());
        o.addProperty("muted", t.muted());
        o.addProperty("solo", t.solo());
        JsonArray off = new JsonArray();
        off.add(t.offset().x); off.add(t.offset().y); off.add(t.offset().z);
        o.add("offset", off);
        o.addProperty("yaw", t.yaw());
        o.addProperty("guitarId", t.guitarId());
        o.addProperty("color", t.color());
        o.addProperty("strapColor", t.strapColor());
        o.addProperty("strung", t.strung());
        o.addProperty("skinPng", Base64.getEncoder().encodeToString(t.skinPng()));
        o.addProperty("skinTextures", t.skinTextures());
        o.addProperty("slimArms", t.slimArms());
        return o;
    }

    private static Song fromJson(JsonObject o) {
        Set<UUID> members = new HashSet<>();
        for (JsonElement e : o.getAsJsonArray("members")) members.add(parseId(e.getAsString()));
        List<TrackMeta> tracks = new ArrayList<>();
        for (JsonElement e : o.getAsJsonArray("tracks")) tracks.add(trackFromJson(e.getAsJsonObject()));
        return new Song(parseId(o.get("id").getAsString()), o.get("name").getAsString(), o.get("bpm").getAsInt(),
                o.get("bars").getAsInt(), o.get("metronome").getAsBoolean(), parseId(o.get("leader").getAsString()),
                members, tracks, o.get("startedAtServerMs").getAsLong(), creditsFromJson(o));
    }

    /** J2 写的 song.json 没有 credits：读成 EMPTY。读出的值照样截断、过滤格式码。 */
    private static Credits creditsFromJson(JsonObject o) {
        if (!o.has("credits")) return Credits.EMPTY;
        JsonObject c = o.getAsJsonObject("credits");
        return new Credits(c.get("artist").getAsString(), c.get("producer").getAsString(), c.get("notes").getAsString())
                .sanitize();
    }

    private static TrackMeta trackFromJson(JsonObject o) {
        JsonArray off = o.getAsJsonArray("offset");
        return new TrackMeta(parseId(o.get("id").getAsString()), parseId(o.get("recorder").getAsString()),
                o.get("recorderName").getAsString(), o.get("sha256").getAsString(), o.get("bytes").getAsInt(),
                o.get("samples").getAsInt(), o.get("volume").getAsFloat(), o.get("muted").getAsBoolean(),
                o.get("solo").getAsBoolean(), new Vec3(off.get(0).getAsDouble(), off.get(1).getAsDouble(), off.get(2).getAsDouble()),
                o.get("yaw").getAsFloat(), o.get("guitarId").getAsString(), o.get("color").getAsInt(),
                o.get("strapColor").getAsInt(), o.get("strung").getAsBoolean(),
                Base64.getDecoder().decode(o.get("skinPng").getAsString()), o.get("skinTextures").getAsString(),
                o.get("slimArms").getAsBoolean());
    }
}
