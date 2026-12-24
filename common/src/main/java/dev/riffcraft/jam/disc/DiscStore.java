package dev.riffcraft.jam.disc;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongStore;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.Direction;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 唱片快照库：{root}/{唱片UUID}/ 里是 song.json、各音轨的 .opus / .timeline 和 disc.json（朝向）。
 * 快照不可变：只有 {@link #burn}、{@link #importSong}、{@link #delete} 会写这个目录，
 * 其余方法（包括 {@link #load}、{@link #toRiffSong}）只读。{@link #tracks()} 返回的 SongStore 也只能用来读音轨。
 * 原子写：先在 {root}/.staging/{唱片UUID}/ 里写全部文件，再整目录改名成 {root}/{唱片UUID}/，
 * 所以磁盘上要么没有这张唱片，要么是完整的一张。调用方负责线程安全。
 */
public final class DiscStore {
    private static final String STAGING = ".staging";
    private static final String DISC_JSON = "disc.json";

    private final Path root;
    private final SongStore.Mover mover;
    private final SongStore songs;
    private final SongStore staging;

    public DiscStore(Path root) {
        this(root, SongStore.ATOMIC_MOVE);
    }

    /** 测试用：注入改名实现，模拟"改名前崩溃"。构造时清掉上次崩溃留下的 .staging。 */
    public DiscStore(Path root, SongStore.Mover mover) {
        this.root = root;
        this.mover = mover;
        this.songs = new SongStore(root, mover).readOnly();   // 快照只读：只有 staging 写，整目录改名进来
        this.staging = new SongStore(root.resolve(STAGING), mover);
        try {
            deleteTree(root.resolve(STAGING));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 给 TrackServer 读音轨用。只读视图：save / write* / deleteTrack / orphan 都抛 UnsupportedOperationException。 */
    public SongStore tracks() { return songs; }

    // ---------- 写：刻录 / 导入 / 删除 ----------

    /** 把录音台的歌复制成一张新唱片。每条音轨先按 sha256 校验 opus ++ timeline，有一条不符整张拒绝。 */
    public DiscSnapshot burn(Song desk, Direction deskFacing, SongStore from, UUID owner) throws IOException {
        UUID discId = UUID.randomUUID();
        List<byte[][]> audio = new ArrayList<>();
        for (TrackMeta t : desk.tracks()) {
            byte[][] a = new byte[][]{readOrThrow(() -> from.readTrack(desk.id(), t.id())),
                    readOrThrow(() -> from.readTimeline(desk.id(), t.id()))};
            verify(t, a[0], a[1]);
            audio.add(a);
        }
        Song snap = new Song(discId, desk.name(), desk.bpm(), desk.bars(), desk.metronome(), owner, java.util.Set.of(),
                desk.tracks(), -1L, desk.credits());
        return write(new DiscSnapshot(discId, snap, deskFacing), audio);
    }

    /** 把 .riffsong 里的歌导入成一张新唱片。唱片 id、音轨 id 全部重新生成，文件里的任何字符串都不会进路径。 */
    public DiscSnapshot importSong(RiffSong s, UUID owner) throws IOException {
        UUID discId = UUID.randomUUID();
        List<TrackMeta> metas = new ArrayList<>();
        List<byte[][]> audio = new ArrayList<>();
        for (RiffSong.Track t : s.tracks()) {
            TrackMeta m = t.meta();
            byte[] opus = t.opus(), timeline = t.timeline();
            metas.add(new TrackMeta(UUID.randomUUID(), m.recorder(), m.recorderName(), sha(opus, timeline),
                    opus.length + timeline.length, m.samples(), m.volume(), m.muted(), m.solo(), m.offset(), m.yaw(),
                    m.guitarId(), m.color(), m.strapColor(), m.strung(), m.skinPng(), m.skinTextures(), m.slimArms()));
            audio.add(new byte[][]{opus, timeline});
        }
        Song snap;
        try {
            snap = new Song(discId, s.name(), s.bpm(), s.bars(), s.metronome(), owner, java.util.Set.of(), metas, -1L,
                    s.credits().sanitize());
        } catch (IllegalArgumentException e) {
            throw new IOException("bad imported song: " + e.getMessage(), e);
        }
        return write(new DiscSnapshot(discId, snap, s.deskFacing()), audio);
    }

    /** 删掉一张唱片。只给"刚写好、扣卡失败"的回滚用；不存在不算错。 */
    public void delete(UUID discId) {
        try {
            deleteTree(root.resolve(discId.toString()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private DiscSnapshot write(DiscSnapshot d, List<byte[][]> audio) throws IOException {
        UUID id = d.discId();
        Path stagingDir = root.resolve(STAGING).resolve(id.toString());
        try {
            staging.save(d.song());
            List<TrackMeta> ts = d.song().tracks();
            for (int i = 0; i < ts.size(); i++) {
                staging.writeTrack(id, ts.get(i).id(), audio.get(i)[0]);
                staging.writeTimeline(id, ts.get(i).id(), audio.get(i)[1]);
            }
            JsonObject o = new JsonObject();
            o.addProperty("version", 1);
            o.addProperty("deskFacing", d.deskFacing().getName());
            Files.writeString(stagingDir.resolve(DISC_JSON), o.toString(), StandardCharsets.UTF_8);
            mover.move(stagingDir, root.resolve(id.toString()));
        } catch (IOException | RuntimeException e) {
            try { deleteTree(stagingDir); } catch (IOException ignored) { }
            deleteIfEmpty(root.resolve(STAGING));
            if (e instanceof UncheckedIOException u) throw u.getCause();
            if (e instanceof IOException io) throw io;
            throw new IOException("cannot write disc " + id + ": " + e, e);
        }
        deleteIfEmpty(root.resolve(STAGING));
        return d;
    }

    // ---------- 读（不改任何文件） ----------

    /** 空 = 没有这张唱片；目录在但内容损坏 / 不符合快照约束都抛 IOException。 */
    public Optional<DiscSnapshot> load(UUID discId) throws IOException {
        Path dir = root.resolve(discId.toString());
        if (!Files.isDirectory(dir)) return Optional.empty();
        Song song = songs.read(discId).orElseThrow(() -> new IOException("disc " + discId + " has no song.json"));
        Direction facing;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(dir.resolve(DISC_JSON), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            if (o.get("version").getAsInt() != 1) throw new IOException("unsupported disc.json version");
            facing = Direction.byName(o.get("deskFacing").getAsString());
            if (facing == null) throw new IOException("bad deskFacing");
            return Optional.of(new DiscSnapshot(discId, song, facing));
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {   // JSON 语法错、字段缺失、快照约束不符
            throw new IOException("bad disc " + discId + ": " + e, e);
        }
    }

    /** 读出整首歌的音频，转成可写 .riffsong 的形式。每条音轨照样校验 sha256。 */
    public RiffSong toRiffSong(DiscSnapshot d) throws IOException {
        Song s = d.song();
        List<RiffSong.Track> out = new ArrayList<>();
        for (TrackMeta t : s.tracks()) {
            byte[] opus = readOrThrow(() -> songs.readTrack(s.id(), t.id()));
            byte[] timeline = readOrThrow(() -> songs.readTimeline(s.id(), t.id()));
            verify(t, opus, timeline);
            out.add(new RiffSong.Track(t, opus, timeline));
        }
        // 标签颜色属于唱片物品、不在快照里：这里给默认值，导出时由调用方用 withLabelColor 换成物品上的颜色
        return new RiffSong(s.name(), s.bpm(), s.bars(), s.metronome(), d.deskFacing(), out, s.credits(),
                LabelColors.DEFAULT);
    }

    // ---------- 内部 ----------

    private interface Read { byte[] get(); }

    private static byte[] readOrThrow(Read r) throws IOException {
        try {
            return r.get();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }

    private static String sha(byte[] opus, byte[] timeline) {
        byte[] all = new byte[opus.length + timeline.length];
        System.arraycopy(opus, 0, all, 0, opus.length);
        System.arraycopy(timeline, 0, all, opus.length, timeline.length);
        return ChunkAssembler.sha256Hex(all);
    }

    private static void verify(TrackMeta t, byte[] opus, byte[] timeline) throws IOException {
        if (opus.length + timeline.length != t.bytes() || !sha(opus, timeline).equalsIgnoreCase(t.sha256())) {
            throw new IOException("track " + t.id() + " is corrupt (sha256 mismatch)");
        }
    }

    private static void deleteIfEmpty(Path dir) {
        try {
            Files.deleteIfExists(dir);   // 非空时抛 DirectoryNotEmptyException，不管
        } catch (IOException ignored) { }
    }

    private static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (Stream<Path> s = Files.walk(p)) {
            for (Path x : (Iterable<Path>) s.sorted(Comparator.reverseOrder())::iterator) Files.delete(x);
        }
    }
}
