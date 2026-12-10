package dev.riffcraft.net;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.net.LiveAudioPayload;
import dev.riffcraft.platform.Network;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class PayloadRoundTripTest {
    private static <P> void roundTrip(StreamCodec<ByteBuf, P> codec, P msg) {
        ByteBuf buf = Unpooled.buffer();
        codec.encode(buf, msg);
        P back = codec.decode(buf);
        assertEquals(msg, back);
        assertEquals(0, buf.readableBytes(), "decoder must consume everything it was given");
    }

    @Test
    void everyPacketSurvivesEncodeDecode() {
        BlockPos pos = new BlockPos(-12, 70, 14);
        roundTrip(ModNetwork.PlayState.CODEC, new ModNetwork.PlayState(true, (byte) 11));
        roundTrip(ModNetwork.PlayStateUpdate.CODEC, new ModNetwork.PlayStateUpdate(40321, false, (byte) 3));
        roundTrip(ModNetwork.PedalBlockParam.CODEC, new ModNetwork.PedalBlockParam(pos, -1, 0.25f));
        roundTrip(ModNetwork.BoardPedalParam.CODEC, new ModNetwork.BoardPedalParam(pos, 4, 2, 0.75f));
        roundTrip(ModNetwork.Stomp.CODEC, new ModNetwork.Stomp(pos, 5));
        roundTrip(ModNetwork.AmpParam.CODEC, new ModNetwork.AmpParam(pos, 6, 1.0f));
        roundTrip(ModNetwork.PedalParam.CODEC, new ModNetwork.PedalParam(true, 1, 0.5f));
        roundTrip(ModNetwork.ClockPing.CODEC, new ModNetwork.ClockPing(-8_123_456_789_012L));
        roundTrip(ModNetwork.ClockPing.CODEC, new ModNetwork.ClockPing(Long.MAX_VALUE));
        roundTrip(ModNetwork.ClockPong.CODEC, new ModNetwork.ClockPong(Long.MIN_VALUE, 987_654_321L));
    }

    private static byte[] bytes(int n, int fill) {
        byte[] b = new byte[n];
        java.util.Arrays.fill(b, (byte) fill);
        return b;
    }

    private static ByteBuf encoded(int seq, int epoch, int frames, int... frameLens) {
        ByteBuf b = Unpooled.buffer();
        b.writeShort(seq);
        b.writeByte(epoch);
        b.writeByte(frames);
        for (int len : frameLens) {
            net.minecraft.network.VarInt.write(b, len);
            b.writeBytes(new byte[len]);
        }
        return b;
    }

    @Test
    void liveAudioPacketsRoundTrip() {
        roundTrip(LiveAudioPayload.LiveAudioUp.CODEC, new LiveAudioPayload.LiveAudioUp(1234, 7, new byte[][]{bytes(80, 1)}));
        roundTrip(LiveAudioPayload.LiveAudioUp.CODEC, new LiveAudioPayload.LiveAudioUp(0, 0, new byte[][]{bytes(1, 2), bytes(400, 3)}));
        roundTrip(LiveAudioPayload.LiveAudioDown.CODEC, new LiveAudioPayload.LiveAudioDown(99999, 3, 200, new byte[][]{bytes(60, 9), bytes(61, 8)}));
    }

    @Test
    void liveAudioSeqWrapAndEpochRoundTrip() {
        var up = new LiveAudioPayload.LiveAudioUp(65535, 255, new byte[][]{bytes(10, 5), bytes(10, 6)});
        ByteBuf buf = Unpooled.buffer();
        LiveAudioPayload.LiveAudioUp.CODEC.encode(buf, up);
        var back = LiveAudioPayload.LiveAudioUp.CODEC.decode(buf);
        assertEquals(65535, back.seq());
        assertEquals(255, back.streamEpoch());
        assertEquals(2, back.frameCount());
        assertEquals(up, back);
        roundTrip(LiveAudioPayload.LiveAudioDown.CODEC, new LiveAudioPayload.LiveAudioDown(0, 65535, 1, new byte[][]{bytes(5, 5)}));
    }

    @Test
    void liveAudioDecoderRejectsBadFrameCountAndSizes() {
        var c = LiveAudioPayload.LiveAudioUp.CODEC;
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> c.decode(encoded(1, 0, 0)));
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> c.decode(encoded(1, 0, 3, 10, 10, 10)));
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> c.decode(encoded(1, 0, 1, 401)));
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> c.decode(encoded(1, 0, 1, 0)));
        assertDoesNotThrow(() -> c.decode(encoded(1, 0, 2, 400, 1)));
    }

    @Test
    void liveAudioOversizeIsRejectedBeforeAllocating() {
        // a hostile length of 2^28 with almost no bytes behind it must fail fast, not try to read/allocate
        ByteBuf b = Unpooled.buffer();
        b.writeShort(1);
        b.writeByte(0);
        b.writeByte(1);
        net.minecraft.network.VarInt.write(b, 1 << 28);
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> LiveAudioPayload.LiveAudioUp.CODEC.decode(b));
    }

    @Test
    void liveAudioEncoderRejectsInvalid() {
        assertThrows(IllegalArgumentException.class, () -> new LiveAudioPayload.LiveAudioUp(1, 0, new byte[0][]));
        assertThrows(IllegalArgumentException.class, () -> new LiveAudioPayload.LiveAudioUp(1, 0, new byte[3][10]));
        assertThrows(IllegalArgumentException.class, () -> new LiveAudioPayload.LiveAudioUp(1, 0, new byte[][]{bytes(401, 0)}));
        assertThrows(IllegalArgumentException.class, () -> new LiveAudioPayload.LiveAudioUp(70000, 0, new byte[][]{bytes(5, 0)}));
    }

    /** 记录登记了哪些包（id 和方向）的假 Network。 */
    private static final class RecordingNetwork implements Network {
        final List<String> toServer = new ArrayList<>();
        final List<String> toClient = new ArrayList<>();
        final Set<String> optional = new java.util.HashSet<>();

        @Override public <P extends CustomPacketPayload> void toServer(CustomPacketPayload.Type<P> type,
                StreamCodec<? super RegistryFriendlyByteBuf, P> codec, BiConsumer<P, ServerPlayer> handler) {
            toServer.add(type.id().toString());
        }
        @Override public <P extends CustomPacketPayload> void toClient(CustomPacketPayload.Type<P> type,
                StreamCodec<? super RegistryFriendlyByteBuf, P> codec, Consumer<P> handler) {
            toClient.add(type.id().toString());
        }
        @Override public <P extends CustomPacketPayload> void toServerOptional(CustomPacketPayload.Type<P> type,
                StreamCodec<? super RegistryFriendlyByteBuf, P> codec, BiConsumer<P, ServerPlayer> handler) {
            toServer(type, codec, handler);
            optional.add(type.id().toString());
        }
        @Override public <P extends CustomPacketPayload> void toClientOptional(CustomPacketPayload.Type<P> type,
                StreamCodec<? super RegistryFriendlyByteBuf, P> codec, Consumer<P> handler) {
            toClient(type, codec, handler);
            optional.add(type.id().toString());
        }
        @Override public void sendToServer(CustomPacketPayload payload) {}
        @Override public void sendToTracking(Entity entity, CustomPacketPayload payload) {}
        @Override public boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type) { return true; }
        @Override public boolean serverAccepts(CustomPacketPayload.Type<?> type) { return true; }
    }

    @Test
    void registersTheSameIdsAndDirectionsAsBefore() {
        RecordingNetwork n = new RecordingNetwork();
        ModNetwork.register(n);
        String m = RiffCraft.MODID + ":";
        assertEquals(Set.of(m + "amp_param", m + "pedal_param", m + "play_state", m + "stomp",
                m + "pedal_block_param", m + "board_pedal_param", m + "live_audio_up", m + "clock_ping"), Set.copyOf(n.toServer));
        assertEquals(8, n.toServer.size());
        assertEquals(List.of(m + "play_state_update", m + "live_audio_down", m + "live_audio_config", m + "clock_pong"), n.toClient);
        // 0.1.0 和 0.1.1 能互相连接：实时音频和 J2 时钟同步的包是可选的，原来的 7 个保持必需
        assertEquals(Set.of(m + "live_audio_up", m + "live_audio_down", m + "live_audio_config",
                m + "clock_ping", m + "clock_pong"), n.optional);
    }

    @Test
    void liveAudioConfigRoundTrips() {
        roundTrip(LiveAudioPayload.LiveAudioConfig.CODEC, new LiveAudioPayload.LiveAudioConfig(true, 48));
        roundTrip(LiveAudioPayload.LiveAudioConfig.CODEC, new LiveAudioPayload.LiveAudioConfig(false, 8));
    }
}
