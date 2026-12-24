package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.song.OpusTrackFile;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TimelineFrame;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/**
 * .riffsong 测试用的固定内容：一首两轨的小歌（每轨两帧假 Opus、3 帧时间线；第一轨带 64×32 皮肤，第二轨没皮肤、没拿琴），
 * 以及手工拼文件的工具（测试恶意文件用）。
 * <p>golden 文件 {@code common/src/test/resources/riffsong/golden-v1.riffsong} 由 {@link #main} 生成一次后提交，
 * 之后格式一改测试就会失败——改格式必须升版本号。
 */
public final class RiffSongFixtures {
    public static final String GOLDEN_RESOURCE = "/riffsong/golden-v1.riffsong";
    public static final String GOLDEN_PATH = "common/src/test/resources/riffsong/golden-v1.riffsong";

    private RiffSongFixtures() {
    }

    /** 只有 PNG 签名 + IHDR 头的"PNG"（服务器也只看文件头）。内容固定，golden 才稳定。 */
    public static byte[] png(int w, int h, int size) {
        byte[] b = new byte[size];
        byte[] sig = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};
        System.arraycopy(sig, 0, b, 0, sig.length);
        b[16] = (byte) (w >>> 24); b[17] = (byte) (w >>> 16); b[18] = (byte) (w >>> 8); b[19] = (byte) w;
        b[20] = (byte) (h >>> 24); b[21] = (byte) (h >>> 16); b[22] = (byte) (h >>> 8); b[23] = (byte) h;
        for (int i = 24; i < size; i++) b[i] = (byte) (i * 7);
        return b;
    }

    /** 两帧假 Opus（内容不是真的 Opus 包，格式层面只看容器）。 */
    public static byte[] opus(int frames) {
        List<byte[]> fs = new java.util.ArrayList<>();
        for (int i = 0; i < frames; i++) fs.add(new byte[]{(byte) (0x10 + i), 0x22, 0x33, (byte) i});
        return new OpusTrackFile(312, fs).encode();
    }

    public static byte[] timeline(double dx) {
        return Timeline.encode(List.of(
                new TimelineFrame(0, false, (byte) 0, 0f, 10f, -5f, 10f, new Vec3(dx, 0, -2)),
                new TimelineFrame(960, true, (byte) 40, 0.25f, 12.5f, -4f, 11f, new Vec3(dx, 0, -2)),
                new TimelineFrame(1920, true, (byte) 80, 0.5f, 15f, -3f, 12f, new Vec3(dx + 0.25, 0, -2))));
    }

    /** 音轨元数据：id / recorder / sha256 / bytes 写文件时不用，读出时重新生成，这里给占位值。 */
    public static TrackMeta meta(String name, int samples, float volume, Vec3 offset, float yaw, String guitarId,
                                 int color, int strap, boolean strung, byte[] skin, boolean slim) {
        return new TrackMeta(UUID.randomUUID(), RiffSongFile.recorderUuid(name), name, "", 0, samples, volume,
                false, false, offset, yaw, guitarId, color, strap, strung, skin, "", slim);
    }

    public static RiffSong small() {
        return new RiffSong("Fixture Song", 120, 4, true, Direction.NORTH, List.of(
                new RiffSong.Track(meta("Kai", 1920, 0.8f, new Vec3(1.5, 0, -2), 180f, "riffcraft:test_guitar",
                        0x3366CC, 14, true, png(64, 32, 64), false), opus(2), timeline(1.5)),
                new RiffSong.Track(new TrackMeta(UUID.randomUUID(), RiffSongFile.recorderUuid("Bob"), "Bob", "", 0,
                        1920, 0.5f, true, true, new Vec3(-1.5, 0, -2), 170f, "", 0, -1, false, new byte[0], "",
                        true), opus(2), timeline(-1.5))));
    }

    public static byte[] golden() throws IOException {
        try (InputStream in = RiffSongFixtures.class.getResourceAsStream(GOLDEN_RESOURCE)) {
            if (in == null) throw new IOException("missing golden " + GOLDEN_RESOURCE);
            return in.readAllBytes();
        }
    }

    // ───────────── 手工拼文件 ─────────────

    /** 一段：种类 + 数据。 */
    public record Section(int kind, byte[] data) {
        public static Section json(String s) { return new Section(RiffSongFile.SONG_JSON, s.getBytes(StandardCharsets.UTF_8)); }
    }

    /** 按 RSNG + 版本 + 各段拼文件（不做任何检查，用来造坏文件）。 */
    public static byte[] assemble(int version, List<Section> sections) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[]{'R', 'S', 'N', 'G'});
        out.write(version >>> 8);
        out.write(version);
        for (Section s : sections) {
            out.write(s.kind);
            int n = s.data.length;
            out.write(n >>> 24); out.write(n >>> 16); out.write(n >>> 8); out.write(n);
            out.writeBytes(s.data);
        }
        return out.toByteArray();
    }

    /** 一条合法音轨的 JSON（字段齐全），extra 为额外插入的 "键":值（可为空串），用 replace 改个别字段。 */
    public static String trackJson(String extra) {
        return "{\"recorderName\":\"Kai\",\"samples\":1920,\"volume\":0.8,\"muted\":false,\"solo\":false,"
                + "\"offset\":[1.5,0.0,-2.0],\"yaw\":180.0,\"guitarId\":\"riffcraft:test_guitar\",\"color\":3355596,"
                + "\"strapColor\":14,\"strung\":true,\"slimArms\":false" + extra + "}";
    }

    /** 整首歌的 JSON，tracks 为若干条 trackJson 用逗号连起来。 */
    public static String songJson(String tracks) {
        return "{\"format\":1,\"name\":\"X\",\"bpm\":120,\"bars\":4,\"metronome\":true,\"deskFacing\":\"north\","
                + "\"tracks\":[" + tracks + "]}";
    }

    /** 用给定的歌 JSON 和 n 条合法音轨数据拼一个文件。 */
    public static byte[] fileWithJson(String json, int tracks) {
        List<Section> s = new java.util.ArrayList<>();
        s.add(Section.json(json));
        for (int i = 0; i < tracks; i++) {
            s.add(new Section(RiffSongFile.TRACK_OPUS, opus(2)));
            s.add(new Section(RiffSongFile.TRACK_TIMELINE, timeline(0)));
            s.add(new Section(RiffSongFile.TRACK_SKIN, png(64, 64, 64)));
        }
        return assemble(RiffSongFile.VERSION, s);
    }

    /** 一条音轨的单文件：把 trackJson 里的 from 换成 to。 */
    public static byte[] oneTrackWith(String from, String to) {
        String t = trackJson("");
        if (!t.contains(from)) throw new IllegalArgumentException("fixture has no " + from);
        return fileWithJson(songJson(t.replace(from, to)), 1);
    }

    /** 生成 golden 文件：参数为输出路径，缺省写到仓库里的资源目录（工作目录 = 仓库根）。 */
    public static void main(String[] args) throws IOException {
        Path out = Path.of(args.length > 0 ? args[0] : GOLDEN_PATH);
        Files.createDirectories(out.getParent());
        Files.write(out, RiffSongFile.write(small()));
        System.out.println("wrote " + out.toAbsolutePath());
    }
}
