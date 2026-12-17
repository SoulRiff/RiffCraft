package dev.riffcraft.jam.disc;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.song.SongLimits;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Utf8String;
import net.minecraft.network.VarInt;
import net.minecraft.network.VarLong;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.DyeColor;

import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 刻录机的网络包（J3 Task 11：导出 + §19 标签颜色；Task 12：导入）。全部是可选频道。
 * 和 {@link SongPayloads} 同一个原则：解码先和上限比再分配，违规抛 {@link DecoderException}
 * （构造时的 IllegalArgumentException 也转成它）；分块每块 ≤ {@link SongPayloads#CHUNK_BYTES}。
 */
public final class DiscPayloads {
    private DiscPayloads() {}

    /** 客户端 → 服务端：在这台刻录机（主格坐标；服务器用 MultiblockBlock.main 再算一次）导出主手的母带唱片。 */
    public record DiscExportRequest(BlockPos burner) implements CustomPacketPayload {
        public static final Type<DiscExportRequest> TYPE = new Type<>(RiffCraft.id("disc_export_request"));
        public static final StreamCodec<ByteBuf, DiscExportRequest> CODEC = StreamCodec.of(
                (b, m) -> b.writeLong(m.burner.asLong()), b -> new DiscExportRequest(BlockPos.of(b.readLong())));

        public DiscExportRequest {
            Objects.requireNonNull(burner);
            burner = burner.immutable();
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 服务端 → 客户端：开始下发一个 .riffsong（总字节、块数、整个文件的 sha256）。 */
    public record DiscExportBegin(UUID transferId, int totalBytes, int chunkCount, String sha256) implements CustomPacketPayload {
        public static final Type<DiscExportBegin> TYPE = new Type<>(RiffCraft.id("disc_export_begin"));
        public static final StreamCodec<ByteBuf, DiscExportBegin> CODEC = StreamCodec.of(
                (b, m) -> {
                    writeUuid(b, m.transferId);
                    VarInt.write(b, m.totalBytes);
                    VarInt.write(b, m.chunkCount);
                    Utf8String.write(b, m.sha256, 64);
                },
                b -> guard(() -> new DiscExportBegin(readUuid(b), readBounded(b, 1, SongPayloads.MAX_TOTAL_HARD, "totalBytes"),
                        readBounded(b, 1, ChunkAssembler.MAX_CHUNKS, "chunkCount"), Utf8String.read(b, 64))));

        public DiscExportBegin {
            Objects.requireNonNull(transferId);
            checkTransfer(totalBytes, chunkCount, sha256);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 服务端 → 客户端：一块数据（1…{@link SongPayloads#CHUNK_BYTES} 字节）。 */
    public record DiscExportChunk(UUID transferId, int index, byte[] data) implements CustomPacketPayload {
        public static final Type<DiscExportChunk> TYPE = new Type<>(RiffCraft.id("disc_export_chunk"));
        public static final StreamCodec<ByteBuf, DiscExportChunk> CODEC = StreamCodec.of(
                (b, m) -> {
                    writeUuid(b, m.transferId);
                    VarInt.write(b, m.index);
                    VarInt.write(b, m.data.length);
                    b.writeBytes(m.data);
                },
                b -> guard(() -> new DiscExportChunk(readUuid(b), readBounded(b, 0, ChunkAssembler.MAX_CHUNKS - 1, "index"),
                        readBytes(b))));

        public DiscExportChunk {
            Objects.requireNonNull(transferId);
            if (index < 0 || index >= ChunkAssembler.MAX_CHUNKS) throw new IllegalArgumentException("index " + index);
            if (data.length < 1 || data.length > SongPayloads.CHUNK_BYTES) throw new IllegalArgumentException("chunk size " + data.length);
            data = data.clone();
        }

        @Override public byte[] data() { return data.clone(); }
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        @Override public boolean equals(Object o) {
            return o instanceof DiscExportChunk c && transferId.equals(c.transferId) && index == c.index && Arrays.equals(data, c.data);
        }
        @Override public int hashCode() { return Objects.hash(transferId, index) * 31 + Arrays.hashCode(data); }
    }

    /** 客户端 → 服务端（§19）：把主手母带唱片的标签换成这种染料（{@link DyeColor#getId()}，0…15）。 */
    public record DiscLabelColor(int dye) implements CustomPacketPayload {
        public static final Type<DiscLabelColor> TYPE = new Type<>(RiffCraft.id("disc_label_color"));
        public static final StreamCodec<ByteBuf, DiscLabelColor> CODEC = StreamCodec.of(
                (b, m) -> VarInt.write(b, m.dye), b -> guard(() -> new DiscLabelColor(readBounded(b, 0, 15, "dye"))));

        public DiscLabelColor {
            if (dye < 0 || dye > 15) throw new IllegalArgumentException("dye " + dye);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // ───────────── 导入（Task 12） ─────────────

    /** 客户端 → 服务端：要在这台刻录机（主格坐标）导入一个 .riffsong（总字节、块数、整个文件的 sha256）。之后依次发 {@link DiscImportChunk}。 */
    public record DiscImportBegin(BlockPos burner, UUID uploadId, int totalBytes, int chunkCount, String sha256) implements CustomPacketPayload {
        public static final Type<DiscImportBegin> TYPE = new Type<>(RiffCraft.id("disc_import_begin"));
        public static final StreamCodec<ByteBuf, DiscImportBegin> CODEC = StreamCodec.of(
                (b, m) -> {
                    b.writeLong(m.burner.asLong());
                    writeUuid(b, m.uploadId);
                    VarInt.write(b, m.totalBytes);
                    VarInt.write(b, m.chunkCount);
                    Utf8String.write(b, m.sha256, 64);
                },
                b -> guard(() -> new DiscImportBegin(BlockPos.of(b.readLong()), readUuid(b),
                        readBounded(b, 1, SongPayloads.MAX_TOTAL_HARD, "totalBytes"),
                        readBounded(b, 1, ChunkAssembler.MAX_CHUNKS, "chunkCount"), Utf8String.read(b, 64))));

        public DiscImportBegin {
            Objects.requireNonNull(burner);
            Objects.requireNonNull(uploadId);
            burner = burner.immutable();
            checkTransfer(totalBytes, chunkCount, sha256);
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 客户端 → 服务端：导入的一块数据（1…{@link SongPayloads#CHUNK_BYTES} 字节）。 */
    public record DiscImportChunk(UUID uploadId, int index, byte[] data) implements CustomPacketPayload {
        public static final Type<DiscImportChunk> TYPE = new Type<>(RiffCraft.id("disc_import_chunk"));
        public static final StreamCodec<ByteBuf, DiscImportChunk> CODEC = StreamCodec.of(
                (b, m) -> {
                    writeUuid(b, m.uploadId);
                    VarInt.write(b, m.index);
                    VarInt.write(b, m.data.length);
                    b.writeBytes(m.data);
                },
                b -> guard(() -> new DiscImportChunk(readUuid(b), readBounded(b, 0, ChunkAssembler.MAX_CHUNKS - 1, "index"),
                        readBytes(b))));

        public DiscImportChunk {
            Objects.requireNonNull(uploadId);
            if (index < 0 || index >= ChunkAssembler.MAX_CHUNKS) throw new IllegalArgumentException("index " + index);
            if (data.length < 1 || data.length > SongPayloads.CHUNK_BYTES) throw new IllegalArgumentException("chunk size " + data.length);
            data = data.clone();
        }

        @Override public byte[] data() { return data.clone(); }
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        @Override public boolean equals(Object o) {
            return o instanceof DiscImportChunk c && uploadId.equals(c.uploadId) && index == c.index && Arrays.equals(data, c.data);
        }
        @Override public int hashCode() { return Objects.hash(uploadId, index) * 31 + Arrays.hashCode(data); }
    }

    /**
     * 服务端 → 客户端：右键刻录机时，以及每次导入开始 / 结束后发来的刻录机状态——能不能导入、冷却还剩多久、今天还剩几次，
     * 以及服务器的歌上限（客户端据此预检，服务器仍会自己再检查一遍）。数字都落在服务器设置允许的范围内。
     */
    public record BurnerState(BlockPos burner, boolean importEnabled, long cooldownLeftMs, int importsLeftToday,
                              int maxTracks, int maxTrackSeconds, int maxBytesPerSong) implements CustomPacketPayload {
        public static final Type<BurnerState> TYPE = new Type<>(RiffCraft.id("burner_state"));
        /** 冷却最长 86400 秒（设置的上限）。 */
        public static final long MAX_COOLDOWN_MS = 86_400_000L;
        public static final StreamCodec<ByteBuf, BurnerState> CODEC = StreamCodec.of(
                (b, m) -> {
                    b.writeLong(m.burner.asLong());
                    b.writeBoolean(m.importEnabled);
                    VarLong.write(b, m.cooldownLeftMs);
                    VarInt.write(b, m.importsLeftToday);
                    VarInt.write(b, m.maxTracks);
                    VarInt.write(b, m.maxTrackSeconds);
                    VarInt.write(b, m.maxBytesPerSong);
                },
                b -> guard(() -> new BurnerState(BlockPos.of(b.readLong()), b.readBoolean(), VarLong.read(b),
                        VarInt.read(b), VarInt.read(b), VarInt.read(b), VarInt.read(b))));

        public BurnerState {
            Objects.requireNonNull(burner);
            burner = burner.immutable();
            if (cooldownLeftMs < 0 || cooldownLeftMs > MAX_COOLDOWN_MS) throw new IllegalArgumentException("cooldownLeftMs " + cooldownLeftMs);
            if (importsLeftToday < 0 || importsLeftToday > 1000) throw new IllegalArgumentException("importsLeftToday " + importsLeftToday);
            if (maxTracks < SongLimits.TRACKS_MIN || maxTracks > SongLimits.TRACKS_MAX) throw new IllegalArgumentException("maxTracks " + maxTracks);
            if (maxTrackSeconds < SongLimits.SECONDS_MIN || maxTrackSeconds > SongLimits.SECONDS_MAX) {
                throw new IllegalArgumentException("maxTrackSeconds " + maxTrackSeconds);
            }
            if (maxBytesPerSong < SongLimits.BYTES_MIN || maxBytesPerSong > SongLimits.BYTES_MAX) {
                throw new IllegalArgumentException("maxBytesPerSong " + maxBytesPerSong);
            }
        }

        /** 这些上限组成的 {@link SongLimits}（orphanDays 客户端用不到，填默认）。 */
        public SongLimits limits() { return new SongLimits(maxTracks, maxTrackSeconds, maxBytesPerSong, SongLimits.DEFAULTS.orphanDays()); }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 服务端 → 客户端：这次导入的结果。key 是语言键（成功时是提示，失败时是原因），arg 填进文字里（歌名、上限等）。收到就该停止发块。 */
    public record DiscImportResult(UUID uploadId, boolean ok, String key, String arg) implements CustomPacketPayload {
        public static final Type<DiscImportResult> TYPE = new Type<>(RiffCraft.id("disc_import_result"));
        public static final int MAX_KEY = 96, MAX_ARG = 128;
        public static final StreamCodec<ByteBuf, DiscImportResult> CODEC = StreamCodec.of(
                (b, m) -> {
                    writeUuid(b, m.uploadId);
                    b.writeBoolean(m.ok);
                    Utf8String.write(b, m.key, MAX_KEY);
                    Utf8String.write(b, m.arg, MAX_ARG);
                },
                b -> guard(() -> new DiscImportResult(readUuid(b), b.readBoolean(), Utf8String.read(b, MAX_KEY), Utf8String.read(b, MAX_ARG))));

        public DiscImportResult {
            Objects.requireNonNull(uploadId);
            Objects.requireNonNull(key);
            arg = arg == null ? "" : arg;
            if (key.length() > MAX_KEY || arg.length() > MAX_ARG) throw new IllegalArgumentException("text too long");
        }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    // ───────────── 工具 ─────────────

    /** 一次分块传输的头：总字节在硬上限内，块数装得下总字节（每块 ≤ CHUNK_BYTES）且每块至少 1 字节，哈希是 64 位十六进制。 */
    private static void checkTransfer(int totalBytes, int chunkCount, String sha256) {
        if (totalBytes < 1 || totalBytes > SongPayloads.MAX_TOTAL_HARD) throw new IllegalArgumentException("totalBytes " + totalBytes);
        if (chunkCount < 1 || chunkCount > totalBytes || chunkCount > ChunkAssembler.MAX_CHUNKS
                || (long) chunkCount * SongPayloads.CHUNK_BYTES < totalBytes) {
            throw new IllegalArgumentException("chunkCount " + chunkCount + " for " + totalBytes);
        }
        if (sha256 == null || sha256.length() != 64) throw new IllegalArgumentException("sha256");
        for (int i = 0; i < 64; i++) if (Character.digit(sha256.charAt(i), 16) < 0) throw new IllegalArgumentException("sha256 not hex");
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

    private static int readBounded(ByteBuf b, int min, int max, String what) {
        int n = VarInt.read(b);
        if (n < min || n > max) throw new DecoderException(what + " " + n + " not in " + min + ".." + max);
        return n;
    }

    /** 块数据：长度先和 CHUNK_BYTES、剩余字节比，再分配。 */
    private static byte[] readBytes(ByteBuf b) {
        int n = VarInt.read(b);
        if (n < 1 || n > SongPayloads.CHUNK_BYTES) throw new DecoderException("chunk size " + n);
        if (n > b.readableBytes()) throw new DecoderException("chunk truncated");
        byte[] a = new byte[n];
        b.readBytes(a);
        return a;
    }
}
