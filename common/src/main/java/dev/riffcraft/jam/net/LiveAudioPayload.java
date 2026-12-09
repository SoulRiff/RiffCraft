package dev.riffcraft.jam.net;

import dev.riffcraft.RiffCraft;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.Arrays;

/**
 * 实时语音/吉他音频包。帧是不透明的 Opus 字节，本类不关心编码。
 * <p>线格式：seq(u16) · streamEpoch(u8) · frameCount(u8, 1–2) · [S2C: senderEntityId(varint)] · 每帧 varint 长度 + 字节。
 * 解码先校验再分配：frameCount 必须 1..2，每帧 1..{@value #MAX_FRAME_BYTES} 字节，违规抛 {@link DecoderException}。
 * <p>{@code seq} 是第一帧的序号（按帧计，16 位回绕）；{@code streamEpoch} 在发送方每次开始新的演奏流时加 1（8 位回绕），
 * 接收方据此重置抖动缓冲，不必等 1 秒停止超时。
 */
public final class LiveAudioPayload {
    private LiveAudioPayload() {}

    public static final int MAX_FRAMES = 2;
    public static final int MAX_FRAME_BYTES = 400;

    /** 客户端 → 服务端。 */
    public record LiveAudioUp(int seq, int streamEpoch, byte[][] frames) implements CustomPacketPayload {
        public static final Type<LiveAudioUp> TYPE = new Type<>(RiffCraft.id("live_audio_up"));
        public static final StreamCodec<ByteBuf, LiveAudioUp> CODEC = StreamCodec.of(
                (buf, m) -> { writeHeader(buf, m.seq, m.streamEpoch, m.frames.length); writeFrames(buf, m.frames); },
                buf -> {
                    int seq = buf.readUnsignedShort();
                    int epoch = buf.readUnsignedByte();
                    int n = readFrameCount(buf);
                    return new LiveAudioUp(seq, epoch, readFrames(buf, n));
                });

        public LiveAudioUp {
            check(seq, streamEpoch, frames);
        }

        public int frameCount() { return frames.length; }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        @Override public boolean equals(Object o) {
            return o instanceof LiveAudioUp u && seq == u.seq && streamEpoch == u.streamEpoch && Arrays.deepEquals(frames, u.frames);
        }
        @Override public int hashCode() { return 31 * (31 * seq + streamEpoch) + Arrays.deepHashCode(frames); }
    }

    /** 服务端 → 附近客户端：同上，另带发送者的实体 id。 */
    public record LiveAudioDown(int senderEntityId, int seq, int streamEpoch, byte[][] frames) implements CustomPacketPayload {
        public static final Type<LiveAudioDown> TYPE = new Type<>(RiffCraft.id("live_audio_down"));
        public static final StreamCodec<ByteBuf, LiveAudioDown> CODEC = StreamCodec.of(
                (buf, m) -> {
                    writeHeader(buf, m.seq, m.streamEpoch, m.frames.length);
                    VarInt.write(buf, m.senderEntityId);
                    writeFrames(buf, m.frames);
                },
                buf -> {
                    int seq = buf.readUnsignedShort();
                    int epoch = buf.readUnsignedByte();
                    int n = readFrameCount(buf);
                    int id = VarInt.read(buf);
                    return new LiveAudioDown(id, seq, epoch, readFrames(buf, n));
                });

        public LiveAudioDown {
            check(seq, streamEpoch, frames);
        }

        public int frameCount() { return frames.length; }

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        @Override public boolean equals(Object o) {
            return o instanceof LiveAudioDown d && senderEntityId == d.senderEntityId && seq == d.seq
                    && streamEpoch == d.streamEpoch && Arrays.deepEquals(frames, d.frames);
        }
        @Override public int hashCode() { return 31 * (31 * (31 * senderEntityId + seq) + streamEpoch) + Arrays.deepHashCode(frames); }
    }

    /**
     * 服务端 → 客户端（登录时发一次）：服务器是否转发实时音频、转发距离。0.1.1 的客户端只有收到 enabled = true
     * 并且服务器有 live_audio_up 频道时才编码上传；0.1.0 的服务器不会发这个包，所以 0.1.1 客户端在旧服务器上什么都不发。
     * 三个实时音频包都是可选频道：0.1.0 与 0.1.1 可以互相加入。
     */
    public record LiveAudioConfig(boolean enabled, int range) implements CustomPacketPayload {
        public static final Type<LiveAudioConfig> TYPE = new Type<>(RiffCraft.id("live_audio_config"));
        public static final StreamCodec<ByteBuf, LiveAudioConfig> CODEC = StreamCodec.of(
                (buf, m) -> { buf.writeBoolean(m.enabled); VarInt.write(buf, m.range); },
                buf -> new LiveAudioConfig(buf.readBoolean(), VarInt.read(buf)));

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    private static void check(int seq, int epoch, byte[][] frames) {
        if (seq < 0 || seq > 0xFFFF) throw new IllegalArgumentException("seq out of u16 range: " + seq);
        if (epoch < 0 || epoch > 0xFF) throw new IllegalArgumentException("streamEpoch out of u8 range: " + epoch);
        if (frames == null || frames.length < 1 || frames.length > MAX_FRAMES) throw new IllegalArgumentException("frameCount must be 1.." + MAX_FRAMES);
        for (byte[] f : frames) {
            if (f == null || f.length < 1 || f.length > MAX_FRAME_BYTES) throw new IllegalArgumentException("frame size must be 1.." + MAX_FRAME_BYTES);
        }
    }

    private static void writeHeader(ByteBuf buf, int seq, int epoch, int frameCount) {
        buf.writeShort(seq);
        buf.writeByte(epoch);
        buf.writeByte(frameCount);
    }

    private static void writeFrames(ByteBuf buf, byte[][] frames) {
        for (byte[] f : frames) {
            VarInt.write(buf, f.length);
            buf.writeBytes(f);
        }
    }

    private static int readFrameCount(ByteBuf buf) {
        int n = buf.readUnsignedByte();
        if (n < 1 || n > MAX_FRAMES) throw new DecoderException("live audio frameCount " + n + " not in 1.." + MAX_FRAMES);
        return n;
    }

    private static byte[][] readFrames(ByteBuf buf, int n) {
        byte[][] frames = new byte[n][];
        for (int i = 0; i < n; i++) {
            int len = VarInt.read(buf);
            if (len < 1 || len > MAX_FRAME_BYTES) throw new DecoderException("live audio frame size " + len + " not in 1.." + MAX_FRAME_BYTES);
            if (len > buf.readableBytes()) throw new DecoderException("live audio frame truncated");
            frames[i] = new byte[len];
            buf.readBytes(frames[i]);
        }
        return frames;
    }
}
