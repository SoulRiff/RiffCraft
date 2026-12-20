package dev.riffcraft.jam.net;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.api.SongSource;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.TrackMeta;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Utf8String;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * J2 录音台的网络包。全部是可选频道（旧客户端/服务器照样能连，只是没有录音台）。
 * <p><b>解码不信任对方</b>：所有字符串、列表、字节数组、声明的长度都先和上限比对，再分配；
 * 违规抛 {@link DecoderException}（构造时的非法参数 IllegalArgumentException 也会被转成它）。
 * <p><b>传输约定</b>：上传/下载的字节流都是 {@code opus 文件字节 ++ 时间线字节}，时间线长度由
 * timelineLength 给出，接收方按它切开。字节流按 {@link #CHUNK_BYTES} 分块，由 {@link ChunkAssembler} 重组。
 * <p><b>皮肤放哪里</b>：{@link SongState} 只带公开元数据（TrackMeta 的 skinPng 恒为空、skinTextures 恒为 ""），
 * 皮肤 PNG 和 skinTextures 放在 {@link TrackDataBegin} 里（随音轨数据一起下发，音轨本来就要按需拉取，
 * 状态包因此保持很小，状态变化广播也不会重复发皮肤）。客户端拉到 TrackDataBegin 后把它们合并进本地 TrackMeta。
 */
public final class SongPayloads {
    private SongPayloads() {}

    public static final int CHUNK_BYTES = ChunkAssembler.DEFAULT_MAX_CHUNK;
    public static final int MAX_NAME = 48;
    /** SET_CREDITS 的文字上限：艺人 32 + 制作人 32 + 备注 64，加两个换行分隔（见 {@link dev.riffcraft.jam.song.Credits#encode}）。 */
    public static final int MAX_CREDITS_TEXT = dev.riffcraft.jam.song.Credits.MAX_ARTIST + dev.riffcraft.jam.song.Credits.MAX_PRODUCER
            + dev.riffcraft.jam.song.Credits.MAX_NOTES + 2;
    public static final int MAX_PLAYER_NAME = 16;
    public static final int MAX_TRACKS = 32;
    public static final int MAX_MEMBERS = 64;
    /** 时间线字节上限（Task 4 裁定）。 */
    public static final int MAX_TIMELINE_BYTES = 65536;
    /** 皮肤 PNG 字节上限（64x64 / 64x32 皮肤至多 16 KB）；保证最大的 TrackUploadBegin 也不超过原版 C2S 的 32767 字节。 */
    public static final int MAX_SKIN_PNG = 16384;
    public static final int MAX_SKIN_TEXTURES = 2048;
    public static final int MAX_ID_STRING = 64;
    /** 编解码器层面的总字节硬上限 = songs.maxBytesPerSong 配置的最大值；真正的上限用 {@link TrackUploadBegin#problem} 再卡一次。 */
    public static final int MAX_TOTAL_HARD = 67108864;
    public static final int MAX_SAMPLES = 48000 * 600;

    // ───────────── 工具 ─────────────

    /** 把数据按 chunk 字节切块（最后一块可能更短）。空数据得空列表。 */
    public static List<byte[]> split(byte[] data, int chunk) {
        if (chunk < 1) throw new IllegalArgumentException("chunk " + chunk);
        List<byte[]> out = new ArrayList<>(data.length / chunk + 1);
        for (long off = 0; off < data.length; off += chunk) {   // long 偏移：chunk 接近 Integer.MAX_VALUE 时 int 会溢出
            out.add(Arrays.copyOfRange(data, (int) off, (int) Math.min(data.length, off + chunk)));
        }
        return out;
    }

    /** 声明的块数是否合理：能装下 total（块 ≤ CHUNK_BYTES），且每块至少 1 字节。 */
    static boolean chunkCountOk(int total, int count) {
        return count >= 1 && count <= total && (long) count * CHUNK_BYTES >= total && count <= ChunkAssembler.MAX_CHUNKS;
    }

    private static <T> T guard(Supplier<T> s) {
        try {
            return s.get();
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new DecoderException(e.getMessage(), e);
        }
    }

    private static void writeUuid(ByteBuf b, UUID u) { b.writeLong(u.getMostSignificantBits()); b.writeLong(u.getLeastSignificantBits()); }
    private static UUID readUuid(ByteBuf b) { return new UUID(b.readLong(), b.readLong()); }

    private static void writeStr(ByteBuf b, String s, int max) { Utf8String.write(b, s, max); }
    private static String readStr(ByteBuf b, int max) { return Utf8String.read(b, max); }

    private static void writeBytes(ByteBuf b, byte[] a, int max) {
        if (a.length > max) throw new IllegalArgumentException("bytes " + a.length + " > " + max);
        VarInt.write(b, a.length);
        b.writeBytes(a);
    }

    private static byte[] readBytes(ByteBuf b, int min, int max) {
        int n = VarInt.read(b);
        if (n < min || n > max) throw new DecoderException("byte array size " + n + " not in " + min + ".." + max);
        if (n > b.readableBytes()) throw new DecoderException("byte array truncated");
        byte[] a = new byte[n];
        b.readBytes(a);
        return a;
    }

    private static int readBounded(ByteBuf b, int min, int max, String what) {
        int n = VarInt.read(b);
        if (n < min || n > max) throw new DecoderException(what + " " + n + " not in " + min + ".." + max);
        return n;
    }

    private static void writeVec3(ByteBuf b, Vec3 v) { b.writeDouble(v.x); b.writeDouble(v.y); b.writeDouble(v.z); }
    private static Vec3 readVec3(ByteBuf b) {
        double x = b.readDouble(), y = b.readDouble(), z = b.readDouble();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) throw new DecoderException("non-finite offset");
        return new Vec3(x, y, z);
    }

    private static float readFiniteFloat(ByteBuf b, String what) {
        float f = b.readFloat();
        if (!Float.isFinite(f)) throw new DecoderException("non-finite " + what);
        return f;
    }

    private static void checkFinite(Vec3 v, float yaw) {
        if (!Double.isFinite(v.x) || !Double.isFinite(v.y) || !Double.isFinite(v.z) || !Float.isFinite(yaw)) {
            throw new IllegalArgumentException("non-finite offset/yaw");
        }
    }

    private static void checkSha(String sha) {
        if (sha.length() != 64) throw new IllegalArgumentException("sha256 must be 64 hex chars");
        for (int i = 0; i < 64; i++) {
            if (Character.digit(sha.charAt(i), 16) < 0) throw new IllegalArgumentException("sha256 not hex");
        }
    }

    private static void checkTransfer(int total, int count, int timelineLength) {
        if (total < 1 || total > MAX_TOTAL_HARD) throw new IllegalArgumentException("totalBytes " + total);
        if (!chunkCountOk(total, count)) throw new IllegalArgumentException("chunkCount " + count + " for total " + total);
        if (timelineLength < 0 || timelineLength > MAX_TIMELINE_BYTES || timelineLength >= total) {
            throw new IllegalArgumentException("timelineLength " + timelineLength);
        }
    }

    /** 公开元数据：不含 skinPng / skinTextures。 */
    private static void writeMeta(ByteBuf b, TrackMeta t) {
        writeUuid(b, t.id());
        writeUuid(b, t.recorder());
        writeStr(b, t.recorderName(), MAX_PLAYER_NAME);
        writeStr(b, t.sha256(), MAX_ID_STRING);
        VarInt.write(b, t.bytes());
        VarInt.write(b, t.samples());
        b.writeFloat(t.volume());
        b.writeBoolean(t.muted());
        b.writeBoolean(t.solo());
        writeVec3(b, t.offset());
        b.writeFloat(t.yaw());
        writeStr(b, t.guitarId(), MAX_ID_STRING);
        b.writeInt(t.color());
        b.writeInt(t.strapColor());
        b.writeBoolean(t.strung());
        b.writeBoolean(t.slimArms());
    }

    private static TrackMeta readMeta(ByteBuf b) {
        UUID id = readUuid(b), recorder = readUuid(b);
        String name = readStr(b, MAX_PLAYER_NAME);
        String sha = readStr(b, MAX_ID_STRING);
        int bytes = readBounded(b, 0, MAX_TOTAL_HARD, "track bytes");
        int samples = readBounded(b, 0, MAX_SAMPLES, "track samples");
        float volume = readFiniteFloat(b, "volume");
        boolean muted = b.readBoolean(), solo = b.readBoolean();
        Vec3 offset = readVec3(b);
        float yaw = readFiniteFloat(b, "yaw");
        String guitar = readStr(b, MAX_ID_STRING);
        int color = b.readInt(), strap = b.readInt();
        boolean strung = b.readBoolean(), slim = b.readBoolean();
        return new TrackMeta(id, recorder, name, sha, bytes, samples, volume, muted, solo, offset, yaw,
                guitar, color, strap, strung, new byte[0], "", slim);
    }

    /** 歌的公开部分（音轨只带公开元数据）。 */
    private static void writeSong(ByteBuf b, Song s) {
        if (s.tracks().size() > MAX_TRACKS) throw new IllegalArgumentException("tracks " + s.tracks().size());
        if (s.members().size() > MAX_MEMBERS) throw new IllegalArgumentException("members " + s.members().size());
        writeUuid(b, s.id());
        writeStr(b, s.name(), MAX_NAME);
        VarInt.write(b, s.bpm());
        VarInt.write(b, s.bars());
        b.writeBoolean(s.metronome());
        writeUuid(b, s.leader());
        VarInt.write(b, s.members().size());
        for (UUID m : s.members()) writeUuid(b, m);
        VarInt.write(b, s.tracks().size());
        for (TrackMeta t : s.tracks()) writeMeta(b, t);
        b.writeLong(s.startedAtServerMs());
        dev.riffcraft.jam.song.Credits.STREAM_CODEC.encode(b, s.credits());   // J3 §19：界面的"唱片信息"要显示当前值
    }

    private static Song readSong(ByteBuf b) {
        UUID id = readUuid(b);
        String name = readStr(b, MAX_NAME);
        int bpm = readBounded(b, SongLimits.MIN_BPM, SongLimits.MAX_BPM, "bpm");
        int bars = readBounded(b, SongLimits.MIN_BARS, SongLimits.MAX_BARS, "bars");
        boolean metronome = b.readBoolean();
        UUID leader = readUuid(b);
        int nm = readBounded(b, 0, MAX_MEMBERS, "members");
        Set<UUID> members = new HashSet<>();
        for (int i = 0; i < nm; i++) members.add(readUuid(b));
        int nt = readBounded(b, 0, MAX_TRACKS, "tracks");
        List<TrackMeta> tracks = new ArrayList<>();
        for (int i = 0; i < nt; i++) tracks.add(readMeta(b));
        long started = b.readLong();
        var credits = dev.riffcraft.jam.song.Credits.STREAM_CODEC.decode(b).sanitize();
        return new Song(id, name, bpm, bars, metronome, leader, members, tracks, started, credits);
    }

    private static <E extends Enum<E>> E readEnum(ByteBuf b, E[] values, String what) {
        int o = VarInt.read(b);
        if (o < 0 || o >= values.length) throw new DecoderException("unknown " + what + " " + o);
        return values[o];
    }

    // ───────────── S2C：录音台状态 ─────────────

    /** 录音阶段：空闲 / 预备拍（count-in）/ 录音中 / 上传中（录完、等录音者传完，30 秒超时）。 */
    public enum RecPhase { IDLE, COUNT_IN, RECORDING, UPLOADING }

    /**
     * 服务端 → 客户端：某个录音台的状态。recorder 为 null 表示没人在录。
     * 末尾三项是服务器当前的上限设置（每首几轨、每轨几秒、每首总字节），客户端面板据此判断录音键可不可按；
     * 解码时按 {@link SongLimits} 的允许范围检查。
     * 最后两项（J3）：来源（录音台 / 唱机）和朝向差（唱机朝向 − 录音时录音台朝向，只取 0 / 90 / 180 / 270，
     * 客户端据此把投影绕唱机转过来，见 {@link dev.riffcraft.jam.song.SourceRotation}）。
     */
    public record SongState(BlockPos pos, Song song, UUID recorder, RecPhase phase, long phaseStartedAtServerMs,
                            int maxTracks, int maxTrackSeconds, int maxBytesPerSong, SongSource source, int yawDelta)
            implements CustomPacketPayload {
        public static final Type<SongState> TYPE = new Type<>(RiffCraft.id("song_state"));
        public static final StreamCodec<ByteBuf, SongState> CODEC = StreamCodec.of(
                (b, m) -> {
                    BlockPos.STREAM_CODEC.encode(b, m.pos);
                    writeSong(b, m.song);
                    b.writeBoolean(m.recorder != null);
                    if (m.recorder != null) writeUuid(b, m.recorder);
                    VarInt.write(b, m.phase.ordinal());
                    b.writeLong(m.phaseStartedAtServerMs);
                    VarInt.write(b, m.maxTracks);
                    VarInt.write(b, m.maxTrackSeconds);
                    VarInt.write(b, m.maxBytesPerSong);
                    VarInt.write(b, m.source.ordinal());
                    VarInt.write(b, m.yawDelta);
                },
                b -> guard(() -> {
                    BlockPos pos = BlockPos.STREAM_CODEC.decode(b);
                    Song song = readSong(b);
                    UUID rec = b.readBoolean() ? readUuid(b) : null;
                    RecPhase phase = readEnum(b, RecPhase.values(), "phase");
                    long started = b.readLong();
                    int tracks = readBounded(b, SongLimits.TRACKS_MIN, SongLimits.TRACKS_MAX, "maxTracks");
                    int secs = readBounded(b, SongLimits.SECONDS_MIN, SongLimits.SECONDS_MAX, "maxTrackSeconds");
                    int bytes = readBounded(b, SongLimits.BYTES_MIN, SongLimits.BYTES_MAX, "maxBytesPerSong");
                    SongSource source = readEnum(b, SongSource.values(), "source");
                    int yaw = VarInt.read(b);
                    if (!validYawDelta(yaw)) throw new DecoderException("yawDelta " + yaw);
                    return new SongState(pos, song, rec, phase, started, tracks, secs, bytes, source, yaw);
                }));

        public SongState {
            Objects.requireNonNull(pos);
            Objects.requireNonNull(song);
            Objects.requireNonNull(phase);
            Objects.requireNonNull(source);
            if (!validYawDelta(yawDelta)) throw new IllegalArgumentException("yawDelta " + yawDelta);
            if (maxTracks < SongLimits.TRACKS_MIN || maxTracks > SongLimits.TRACKS_MAX) throw new IllegalArgumentException("maxTracks " + maxTracks);
            if (maxTrackSeconds < SongLimits.SECONDS_MIN || maxTrackSeconds > SongLimits.SECONDS_MAX) {
                throw new IllegalArgumentException("maxTrackSeconds " + maxTrackSeconds);
            }
            if (maxBytesPerSong < SongLimits.BYTES_MIN || maxBytesPerSong > SongLimits.BYTES_MAX) {
                throw new IllegalArgumentException("maxBytesPerSong " + maxBytesPerSong);
            }
        }

        public SongState(BlockPos pos, Song song, UUID recorder, RecPhase phase, long phaseStartedAtServerMs, SongLimits limits,
                         SongSource source, int yawDelta) {
            this(pos, song, recorder, phase, phaseStartedAtServerMs, limits.maxTracks(), limits.maxTrackSeconds(),
                    limits.maxBytesPerSong(), source, yawDelta);
        }

        /** J2 的完整写法：来源 DESK、朝向差 0。 */
        public SongState(BlockPos pos, Song song, UUID recorder, RecPhase phase, long phaseStartedAtServerMs,
                         int maxTracks, int maxTrackSeconds, int maxBytesPerSong) {
            this(pos, song, recorder, phase, phaseStartedAtServerMs, maxTracks, maxTrackSeconds, maxBytesPerSong, SongSource.DESK, 0);
        }

        /** 录音台的写法（J2）：来源 DESK、朝向差 0。 */
        public SongState(BlockPos pos, Song song, UUID recorder, RecPhase phase, long phaseStartedAtServerMs, SongLimits limits) {
            this(pos, song, recorder, phase, phaseStartedAtServerMs, limits, SongSource.DESK, 0);
        }

        /** 朝向差只取 90 的整数倍，0..270。 */
        public static boolean validYawDelta(int d) {
            return d == 0 || d == 90 || d == 180 || d == 270;
        }

        /** 不带上限的写法（测试用）：按默认上限。 */
        public SongState(BlockPos pos, Song song, UUID recorder, RecPhase phase, long phaseStartedAtServerMs) {
            this(pos, song, recorder, phase, phaseStartedAtServerMs, SongLimits.DEFAULTS);
        }

        /** 服务器的上限（孤立歌保留天数不随包发送，填默认值）。 */
        public SongLimits limits() {
            return new SongLimits(maxTracks, maxTrackSeconds, maxBytesPerSong, SongLimits.DEFAULTS.orphanDays());
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 服务端 → 客户端：这台录音台没了（被拆，歌已转为孤立）。客户端丢掉它的状态、停止播放。 */
    public record SongRemoved(BlockPos pos) implements CustomPacketPayload {
        public static final Type<SongRemoved> TYPE = new Type<>(RiffCraft.id("song_removed"));
        public static final StreamCodec<ByteBuf, SongRemoved> CODEC = StreamCodec.of(
                (b, m) -> BlockPos.STREAM_CODEC.encode(b, m.pos),
                b -> new SongRemoved(BlockPos.STREAM_CODEC.decode(b)));

        public SongRemoved {
            Objects.requireNonNull(pos);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // ───────────── 自由站位录音：接入 / 预留位 ─────────────

    /** 接入声明的操作：心跳（每 2 秒，声明"我的链终点是这台录音台"）、断开、建预留位、取消预留位。 */
    public enum LinkOp { HEARTBEAT, DISCONNECT, RESERVE, CANCEL }

    /** 客户端 → 服务端：对录音台 pos 的接入声明。服务端限速、校验距离 / 手持吉他 / 方块。 */
    public record DeskLink(BlockPos pos, LinkOp op) implements CustomPacketPayload {
        public static final Type<DeskLink> TYPE = new Type<>(RiffCraft.id("desk_link"));
        public static final StreamCodec<ByteBuf, DeskLink> CODEC = StreamCodec.of(
                (b, m) -> {
                    BlockPos.STREAM_CODEC.encode(b, m.pos);
                    VarInt.write(b, m.op.ordinal());
                },
                b -> guard(() -> new DeskLink(BlockPos.STREAM_CODEC.decode(b), readEnum(b, LinkOp.values(), "link op"))));

        public DeskLink {
            Objects.requireNonNull(pos);
            Objects.requireNonNull(op);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * 客户端 → 服务端：调整某条音轨投影的站位（录音台面板的方向键）。dx、dz 是半格步数、dyaw 是 15° 步数，各为 −1 / 0 / 1，
     * 以台面朝向为参照（见 ProjectionMove）；reset 留给唱机（恢复录音时的站位），录音台不接。
     */
    public record MoveProjection(BlockPos pos, UUID track, int dx, int dz, int dyaw, boolean reset) implements CustomPacketPayload {
        public static final Type<MoveProjection> TYPE = new Type<>(RiffCraft.id("move_projection"));
        public static final StreamCodec<ByteBuf, MoveProjection> CODEC = StreamCodec.of(
                (b, m) -> {
                    BlockPos.STREAM_CODEC.encode(b, m.pos);
                    writeUuid(b, m.track);
                    b.writeByte(m.dx);
                    b.writeByte(m.dz);
                    b.writeByte(m.dyaw);
                    b.writeBoolean(m.reset);
                },
                b -> guard(() -> new MoveProjection(BlockPos.STREAM_CODEC.decode(b), readUuid(b), b.readByte(), b.readByte(), b.readByte(),
                        b.readBoolean())));

        public MoveProjection {
            Objects.requireNonNull(pos);
            Objects.requireNonNull(track);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * 服务端 → 客户端：这台唱机上各条音轨的投影站位覆盖（面板调过的才有；空表 = 没有覆盖）。
     * 和这台唱机的 SongState 发给同一批玩家；每次有变化和每次发 SongState 时都带上，客户端按 pos 整表替换。
     */
    public record PlayerOffsets(BlockPos pos, Map<UUID, dev.riffcraft.jam.disc.PlayerOverrides.Offset> offsets) implements CustomPacketPayload {
        public static final Type<PlayerOffsets> TYPE = new Type<>(RiffCraft.id("player_offsets"));
        public static final StreamCodec<ByteBuf, PlayerOffsets> CODEC = StreamCodec.of(
                (b, m) -> {
                    BlockPos.STREAM_CODEC.encode(b, m.pos);
                    VarInt.write(b, m.offsets.size());
                    for (var e : m.offsets.entrySet()) {
                        writeUuid(b, e.getKey());
                        b.writeDouble(e.getValue().offset().x);
                        b.writeDouble(e.getValue().offset().y);
                        b.writeDouble(e.getValue().offset().z);
                        b.writeFloat(e.getValue().yaw());
                    }
                },
                b -> guard(() -> {
                    BlockPos pos = BlockPos.STREAM_CODEC.decode(b);
                    int n = VarInt.read(b);
                    if (n < 0 || n > dev.riffcraft.jam.disc.PlayerOverrides.MAX) throw new IllegalArgumentException("too many offsets: " + n);
                    Map<UUID, dev.riffcraft.jam.disc.PlayerOverrides.Offset> out = new java.util.LinkedHashMap<>();
                    for (int i = 0; i < n; i++) {
                        UUID id = readUuid(b);
                        net.minecraft.world.phys.Vec3 v = new net.minecraft.world.phys.Vec3(b.readDouble(), b.readDouble(), b.readDouble());
                        out.put(id, new dev.riffcraft.jam.disc.PlayerOverrides.Offset(v, b.readFloat()));
                    }
                    return new PlayerOffsets(pos, out);
                }));

        public PlayerOffsets {
            Objects.requireNonNull(pos);
            offsets = Map.copyOf(offsets);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 客户端 → 服务端：唱机面板的"取出唱片"。服务端限速、校验距离 / 区块 / 方块。 */
    public record EjectDisc(BlockPos pos) implements CustomPacketPayload {
        public static final Type<EjectDisc> TYPE = new Type<>(RiffCraft.id("eject_disc"));
        public static final StreamCodec<ByteBuf, EjectDisc> CODEC = StreamCodec.of(
                (b, m) -> BlockPos.STREAM_CODEC.encode(b, m.pos),
                b -> guard(() -> new EjectDisc(BlockPos.STREAM_CODEC.decode(b))));

        public EjectDisc {
            Objects.requireNonNull(pos);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /**
     * 服务端 → 客户端：玩家自己的预留位状态。pos 为 {@link BlockPos#ZERO} 且 reserved = false 表示没有预留位；
     * busyByOther = 同一台录音台上别人正在录（黄点）。
     */
    public record ArmState(BlockPos pos, boolean reserved, boolean busyByOther) implements CustomPacketPayload {
        public static final Type<ArmState> TYPE = new Type<>(RiffCraft.id("arm_state"));
        public static final StreamCodec<ByteBuf, ArmState> CODEC = StreamCodec.of(
                (b, m) -> {
                    BlockPos.STREAM_CODEC.encode(b, m.pos);
                    b.writeBoolean(m.reserved);
                    b.writeBoolean(m.busyByOther);
                },
                b -> guard(() -> new ArmState(BlockPos.STREAM_CODEC.decode(b), b.readBoolean(), b.readBoolean())));

        /** 没有预留位。 */
        public static final ArmState NONE = new ArmState(BlockPos.ZERO, false, false);

        public ArmState {
            Objects.requireNonNull(pos);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // ───────────── C2S：命令 ─────────────

    /**
     * 录音台操作。参数含义（没列的参数忽略，发送方填默认值）：
     * <ul>
     * <li>MUTE / SOLO：target = 音轨，flag = 新状态</li>
     * <li>VOLUME：target = 音轨，value = 音量</li>
     * <li>DELETE_TRACK：target = 音轨</li>
     * <li>SET_SETTINGS：a = bpm，b = 小节数，flag = 节拍器</li>
     * <li>RENAME：text = 歌名（≤ 48）</li>
     * <li>ADD_MEMBER / REMOVE_MEMBER：target = 玩家</li>
     * <li>RECORD / STOP_RECORD / PLAY / STOP / REWIND / CLEAR：无参数</li>
     * <li>BURN：无参数；把这首歌刻成母带唱片（J3），扣发送者背包里的 1 张空白唱片</li>
     * <li>SET_CREDITS：text = 唱片信息（§19，{@link dev.riffcraft.jam.song.Credits#encode}，≤ {@link #MAX_CREDITS_TEXT}）；只有队长</li>
     * </ul>
     * 新操作只能加在末尾（线上传的是序号）。
     */
    public enum Op {
        RECORD, STOP_RECORD, PLAY, STOP, REWIND, MUTE, SOLO, VOLUME, DELETE_TRACK, CLEAR, SET_SETTINGS, RENAME,
        ADD_MEMBER, REMOVE_MEMBER, BURN, SET_CREDITS
    }

    /** 命令里 text 的上限：唱片信息比歌名长，其余命令都按歌名的 48。 */
    public static int maxText(Op op) { return op == Op.SET_CREDITS ? MAX_CREDITS_TEXT : MAX_NAME; }

    /** 客户端 → 服务端。target 可为 null。 */
    public record SongCommand(BlockPos pos, Op op, UUID target, int a, int b, float value, boolean flag, String text)
            implements CustomPacketPayload {
        public static final Type<SongCommand> TYPE = new Type<>(RiffCraft.id("song_command"));
        public static final StreamCodec<ByteBuf, SongCommand> CODEC = StreamCodec.of(
                (buf, m) -> {
                    BlockPos.STREAM_CODEC.encode(buf, m.pos);
                    VarInt.write(buf, m.op.ordinal());
                    buf.writeBoolean(m.target != null);
                    if (m.target != null) writeUuid(buf, m.target);
                    buf.writeInt(m.a);
                    buf.writeInt(m.b);
                    buf.writeFloat(m.value);
                    buf.writeBoolean(m.flag);
                    writeStr(buf, m.text, maxText(m.op));
                },
                buf -> guard(() -> {
                    BlockPos pos = BlockPos.STREAM_CODEC.decode(buf);
                    Op op = readEnum(buf, Op.values(), "op");
                    UUID target = buf.readBoolean() ? readUuid(buf) : null;
                    int a = buf.readInt(), b = buf.readInt();
                    float value = readFiniteFloat(buf, "value");
                    boolean flag = buf.readBoolean();
                    return new SongCommand(pos, op, target, a, b, value, flag, readStr(buf, maxText(op)));
                }));

        public SongCommand {
            Objects.requireNonNull(pos);
            Objects.requireNonNull(op);
            text = text == null ? "" : text;
            if (!Float.isFinite(value)) throw new IllegalArgumentException("non-finite value");
        }

        public static SongCommand of(BlockPos pos, Op op) { return new SongCommand(pos, op, null, 0, 0, 0f, false, ""); }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // ───────────── C2S：上传 ─────────────

    /**
     * 客户端 → 服务端：开始上传一条新录的音轨。uploadId 之后即为音轨 id。字节流 = opus ++ 时间线，
     * 长度 totalBytes，分 chunkCount 块；timelineLength 是尾部时间线的字节数。
     * 元数据里没有录音者（服务器按发送者填）；skinPng 可为空数组。
     * offset、yaw、guitarId、color、strapColor、strung、skinPng、skinTextures、slimArms 的含义与取值约定见 {@link TrackMeta}。
     */
    public record TrackUploadBegin(BlockPos pos, UUID uploadId, int totalBytes, int chunkCount, String sha256,
                                   int samples, int timelineLength, Vec3 offset, float yaw, String guitarId,
                                   int color, int strapColor, boolean strung, byte[] skinPng, String skinTextures,
                                   boolean slimArms) implements CustomPacketPayload {
        public static final Type<TrackUploadBegin> TYPE = new Type<>(RiffCraft.id("track_upload_begin"));
        public static final StreamCodec<ByteBuf, TrackUploadBegin> CODEC = StreamCodec.of(
                (b, m) -> {
                    BlockPos.STREAM_CODEC.encode(b, m.pos);
                    writeUuid(b, m.uploadId);
                    VarInt.write(b, m.totalBytes);
                    VarInt.write(b, m.chunkCount);
                    writeStr(b, m.sha256, 64);
                    VarInt.write(b, m.samples);
                    VarInt.write(b, m.timelineLength);
                    writeVec3(b, m.offset);
                    b.writeFloat(m.yaw);
                    writeStr(b, m.guitarId, MAX_ID_STRING);
                    b.writeInt(m.color);
                    b.writeInt(m.strapColor);
                    b.writeBoolean(m.strung);
                    writeBytes(b, m.skinPng, MAX_SKIN_PNG);
                    writeStr(b, m.skinTextures, MAX_SKIN_TEXTURES);
                    b.writeBoolean(m.slimArms);
                },
                b -> guard(() -> {
                    BlockPos pos = BlockPos.STREAM_CODEC.decode(b);
                    UUID id = readUuid(b);
                    int total = readBounded(b, 1, MAX_TOTAL_HARD, "totalBytes");
                    int count = readBounded(b, 1, ChunkAssembler.MAX_CHUNKS, "chunkCount");
                    String sha = readStr(b, 64);
                    int samples = readBounded(b, 1, MAX_SAMPLES, "samples");
                    int tl = readBounded(b, 0, MAX_TIMELINE_BYTES, "timelineLength");
                    Vec3 offset = readVec3(b);
                    float yaw = readFiniteFloat(b, "yaw");
                    String guitar = readStr(b, MAX_ID_STRING);
                    int color = b.readInt(), strap = b.readInt();
                    boolean strung = b.readBoolean();
                    byte[] skin = readBytes(b, 0, MAX_SKIN_PNG);
                    String tex = readStr(b, MAX_SKIN_TEXTURES);
                    return new TrackUploadBegin(pos, id, total, count, sha, samples, tl, offset, yaw, guitar,
                            color, strap, strung, skin, tex, b.readBoolean());
                }));

        public TrackUploadBegin {
            Objects.requireNonNull(pos);
            Objects.requireNonNull(uploadId);
            Objects.requireNonNull(offset);
            sha256 = sha256 == null ? "" : sha256;
            guitarId = guitarId == null ? "" : guitarId;
            skinTextures = skinTextures == null ? "" : skinTextures;
            skinPng = skinPng == null ? new byte[0] : skinPng.clone();
            checkTransfer(totalBytes, chunkCount, timelineLength);
            checkSha(sha256);
            checkFinite(offset, yaw);
            if (samples < 1 || samples > MAX_SAMPLES) throw new IllegalArgumentException("samples " + samples);
            if (skinPng.length > MAX_SKIN_PNG) throw new IllegalArgumentException("skinPng");
        }

        @Override public byte[] skinPng() { return skinPng.clone(); }

        /** 服务端再按配置的上限卡一次（总字节 ≤ maxBytesPerSong，采样数 ≤ maxTrackSeconds × 48000）。返回 null 表示通过，否则是拒绝原因。 */
        public String problem(SongLimits limits) {
            if (totalBytes > limits.maxBytesPerSong()) return "upload " + totalBytes + " > maxBytesPerSong " + limits.maxBytesPerSong();
            if (samples > (long) limits.maxTrackSeconds() * Song.SAMPLE_RATE) {
                return "samples " + samples + " > maxTrackSeconds " + limits.maxTrackSeconds();
            }
            return null;
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        @Override public boolean equals(Object o) {
            return o instanceof TrackUploadBegin t && pos.equals(t.pos) && uploadId.equals(t.uploadId)
                    && totalBytes == t.totalBytes && chunkCount == t.chunkCount && sha256.equals(t.sha256)
                    && samples == t.samples && timelineLength == t.timelineLength && offset.equals(t.offset)
                    && Float.compare(yaw, t.yaw) == 0 && guitarId.equals(t.guitarId) && color == t.color
                    && strapColor == t.strapColor && strung == t.strung && Arrays.equals(skinPng, t.skinPng)
                    && skinTextures.equals(t.skinTextures) && slimArms == t.slimArms;
        }
        @Override public int hashCode() { return Objects.hash(pos, uploadId, totalBytes, sha256) * 31 + Arrays.hashCode(skinPng); }
    }

    /** 客户端 → 服务端：一块上传数据（≤ {@link #CHUNK_BYTES}）。 */
    public record TrackUploadChunk(UUID uploadId, int index, byte[] data) implements CustomPacketPayload {
        public static final Type<TrackUploadChunk> TYPE = new Type<>(RiffCraft.id("track_upload_chunk"));
        public static final StreamCodec<ByteBuf, TrackUploadChunk> CODEC = StreamCodec.of(
                (b, m) -> { writeUuid(b, m.uploadId); VarInt.write(b, m.index); writeBytes(b, m.data, CHUNK_BYTES); },
                b -> guard(() -> new TrackUploadChunk(readUuid(b), readBounded(b, 0, ChunkAssembler.MAX_CHUNKS - 1, "index"),
                        readBytes(b, 1, CHUNK_BYTES))));

        public TrackUploadChunk {
            Objects.requireNonNull(uploadId);
            if (index < 0 || index >= ChunkAssembler.MAX_CHUNKS) throw new IllegalArgumentException("index " + index);
            if (data.length < 1 || data.length > CHUNK_BYTES) throw new IllegalArgumentException("chunk size " + data.length);
            data = data.clone();
        }

        @Override public byte[] data() { return data.clone(); }
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        @Override public boolean equals(Object o) {
            return o instanceof TrackUploadChunk c && uploadId.equals(c.uploadId) && index == c.index && Arrays.equals(data, c.data);
        }
        @Override public int hashCode() { return Objects.hash(uploadId, index) * 31 + Arrays.hashCode(data); }
    }

    // ───────────── 下载 ─────────────

    /** 客户端 → 服务端：请求某条音轨的数据。 */
    public record TrackRequest(UUID songId, UUID trackId) implements CustomPacketPayload {
        public static final Type<TrackRequest> TYPE = new Type<>(RiffCraft.id("track_request"));
        public static final StreamCodec<ByteBuf, TrackRequest> CODEC = StreamCodec.of(
                (b, m) -> { writeUuid(b, m.songId); writeUuid(b, m.trackId); },
                b -> new TrackRequest(readUuid(b), readUuid(b)));

        public TrackRequest {
            Objects.requireNonNull(songId);
            Objects.requireNonNull(trackId);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 服务端 → 客户端：开始下发一条音轨。字节流 = opus ++ 时间线；皮肤 PNG / skinTextures 在这里（见类注释）。 */
    public record TrackDataBegin(UUID songId, UUID trackId, int totalBytes, int chunkCount, String sha256,
                                 int timelineLength, byte[] skinPng, String skinTextures) implements CustomPacketPayload {
        public static final Type<TrackDataBegin> TYPE = new Type<>(RiffCraft.id("track_data_begin"));
        public static final StreamCodec<ByteBuf, TrackDataBegin> CODEC = StreamCodec.of(
                (b, m) -> {
                    writeUuid(b, m.songId);
                    writeUuid(b, m.trackId);
                    VarInt.write(b, m.totalBytes);
                    VarInt.write(b, m.chunkCount);
                    writeStr(b, m.sha256, 64);
                    VarInt.write(b, m.timelineLength);
                    writeBytes(b, m.skinPng, MAX_SKIN_PNG);
                    writeStr(b, m.skinTextures, MAX_SKIN_TEXTURES);
                },
                b -> guard(() -> new TrackDataBegin(readUuid(b), readUuid(b),
                        readBounded(b, 1, MAX_TOTAL_HARD, "totalBytes"),
                        readBounded(b, 1, ChunkAssembler.MAX_CHUNKS, "chunkCount"),
                        readStr(b, 64), readBounded(b, 0, MAX_TIMELINE_BYTES, "timelineLength"),
                        readBytes(b, 0, MAX_SKIN_PNG), readStr(b, MAX_SKIN_TEXTURES))));

        public TrackDataBegin {
            Objects.requireNonNull(songId);
            Objects.requireNonNull(trackId);
            sha256 = sha256 == null ? "" : sha256;
            skinTextures = skinTextures == null ? "" : skinTextures;
            skinPng = skinPng == null ? new byte[0] : skinPng.clone();
            checkTransfer(totalBytes, chunkCount, timelineLength);
            checkSha(sha256);
            if (skinPng.length > MAX_SKIN_PNG) throw new IllegalArgumentException("skinPng");
        }

        @Override public byte[] skinPng() { return skinPng.clone(); }
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        @Override public boolean equals(Object o) {
            return o instanceof TrackDataBegin t && songId.equals(t.songId) && trackId.equals(t.trackId)
                    && totalBytes == t.totalBytes && chunkCount == t.chunkCount && sha256.equals(t.sha256)
                    && timelineLength == t.timelineLength && Arrays.equals(skinPng, t.skinPng) && skinTextures.equals(t.skinTextures);
        }
        @Override public int hashCode() { return Objects.hash(songId, trackId, totalBytes, sha256) * 31 + Arrays.hashCode(skinPng); }
    }

    /** 服务端 → 客户端：一块下发数据。 */
    public record TrackDataChunk(UUID trackId, int index, byte[] data) implements CustomPacketPayload {
        public static final Type<TrackDataChunk> TYPE = new Type<>(RiffCraft.id("track_data_chunk"));
        public static final StreamCodec<ByteBuf, TrackDataChunk> CODEC = StreamCodec.of(
                (b, m) -> { writeUuid(b, m.trackId); VarInt.write(b, m.index); writeBytes(b, m.data, CHUNK_BYTES); },
                b -> guard(() -> new TrackDataChunk(readUuid(b), readBounded(b, 0, ChunkAssembler.MAX_CHUNKS - 1, "index"),
                        readBytes(b, 1, CHUNK_BYTES))));

        public TrackDataChunk {
            Objects.requireNonNull(trackId);
            if (index < 0 || index >= ChunkAssembler.MAX_CHUNKS) throw new IllegalArgumentException("index " + index);
            if (data.length < 1 || data.length > CHUNK_BYTES) throw new IllegalArgumentException("chunk size " + data.length);
            data = data.clone();
        }

        @Override public byte[] data() { return data.clone(); }
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        @Override public boolean equals(Object o) {
            return o instanceof TrackDataChunk c && trackId.equals(c.trackId) && index == c.index && Arrays.equals(data, c.data);
        }
        @Override public int hashCode() { return Objects.hash(trackId, index) * 31 + Arrays.hashCode(data); }
    }
}
