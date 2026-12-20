package dev.riffcraft.net;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.LiveAudioPayload;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.TrackMeta;
import dev.riffcraft.platform.Network;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.Utf8String;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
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
                m + "pedal_block_param", m + "board_pedal_param", m + "live_audio_up", m + "clock_ping",
                m + "song_command", m + "track_upload_begin", m + "track_upload_chunk", m + "track_request",
                m + "disc_export_request", m + "disc_label_color", m + "disc_import_begin", m + "disc_import_chunk", m + "milestone", m + "desk_link", m + "move_projection", m + "eject_disc"),
                Set.copyOf(n.toServer));
        assertEquals(20, n.toServer.size(), "ids must be unique");
        assertEquals(List.of(m + "play_state_update", m + "live_audio_down", m + "live_audio_config", m + "clock_pong",
                m + "song_state", m + "song_removed", m + "track_data_begin", m + "track_data_chunk",
                m + "player_offsets", m + "arm_state", m + "disc_export_begin", m + "disc_export_chunk", m + "burner_state", m + "disc_import_result"), n.toClient);
        // 0.1.0 和 0.1.1 能互相连接：实时音频和 J2 时钟同步的包是可选的，原来的 7 个保持必需
        assertEquals(Set.of(m + "live_audio_up", m + "live_audio_down", m + "live_audio_config",
                m + "clock_ping", m + "clock_pong", m + "song_command", m + "track_upload_begin", m + "track_upload_chunk",
                m + "track_request", m + "song_state", m + "song_removed", m + "track_data_begin", m + "track_data_chunk",
                m + "disc_export_request", m + "disc_label_color", m + "disc_export_begin", m + "disc_export_chunk",
                m + "disc_import_begin", m + "disc_import_chunk", m + "burner_state", m + "disc_import_result",
                m + "milestone", m + "desk_link", m + "move_projection", m + "arm_state", m + "eject_disc", m + "player_offsets"), n.optional);
    }

    @Test
    void deskLinkAndArmStateRoundTrip() {
        for (SongPayloads.LinkOp op : SongPayloads.LinkOp.values()) roundTrip(SongPayloads.DeskLink.CODEC, new SongPayloads.DeskLink(DESK, op));
        roundTrip(SongPayloads.ArmState.CODEC, new SongPayloads.ArmState(DESK, true, false));
        roundTrip(SongPayloads.ArmState.CODEC, new SongPayloads.ArmState(DESK, true, true));
        roundTrip(SongPayloads.ArmState.CODEC, SongPayloads.ArmState.NONE);
        ByteBuf bad = Unpooled.buffer();
        BlockPos.STREAM_CODEC.encode(bad, DESK);
        net.minecraft.network.VarInt.write(bad, 99);
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> SongPayloads.DeskLink.CODEC.decode(bad));
    }

    @Test
    void moveProjectionRoundTrips() {
        roundTrip(SongPayloads.MoveProjection.CODEC, new SongPayloads.MoveProjection(DESK, new UUID(1, 2), 1, -1, 0, false));
        roundTrip(SongPayloads.MoveProjection.CODEC, new SongPayloads.MoveProjection(DESK, new UUID(1, 2), 0, 0, -1, true));
    }

    @Test
    void playerOffsetsAndEjectRoundTrip() {
        roundTrip(SongPayloads.PlayerOffsets.CODEC, new SongPayloads.PlayerOffsets(DESK, java.util.Map.of()));
        roundTrip(SongPayloads.PlayerOffsets.CODEC, new SongPayloads.PlayerOffsets(DESK, java.util.Map.of(
                new UUID(1, 2), new dev.riffcraft.jam.disc.PlayerOverrides.Offset(new net.minecraft.world.phys.Vec3(1.5, 0, -2), 30f))));
        roundTrip(SongPayloads.EjectDisc.CODEC, new SongPayloads.EjectDisc(DESK));
    }

    @Test
    void liveAudioConfigRoundTrips() {
        roundTrip(LiveAudioPayload.LiveAudioConfig.CODEC, new LiveAudioPayload.LiveAudioConfig(true, 48));
        roundTrip(LiveAudioPayload.LiveAudioConfig.CODEC, new LiveAudioPayload.LiveAudioConfig(false, 8));
    }

    private static final String SHA = "ab".repeat(32);
    private static final BlockPos DESK = new BlockPos(3, 64, -9);

    private static TrackMeta meta(int seed, boolean withSkin) {
        return new TrackMeta(new UUID(seed, 1), new UUID(seed, 2), "Kai" + seed, SHA, 12345, 48000 * 8, 0.8f, seed % 2 == 0,
                false, new Vec3(1.5, -0.25, 2.0), 33.5f, "riffcraft:strat", 0xFF3366, 0x112233, true,
                withSkin ? bytes(500, 7) : new byte[0], withSkin ? "textures-base64" : "", seed % 2 == 1);
    }

    @Test
    void songStateRoundTripsWithoutSkins() {
        UUID leader = new UUID(9, 9);
        Song song = new Song(new UUID(5, 5), "Midnight loop", 96, 8, false, leader, Set.of(leader, new UUID(8, 8)),
                List.of(meta(1, false), meta(2, false)), 123_456_789L);
        roundTrip(SongPayloads.SongState.CODEC, new SongPayloads.SongState(DESK, song, leader, SongPayloads.RecPhase.RECORDING, 99L));
        roundTrip(SongPayloads.SongState.CODEC, new SongPayloads.SongState(DESK, Song.create(new UUID(1, 1), leader), null, SongPayloads.RecPhase.IDLE, -1L));
        roundTrip(SongPayloads.SongRemoved.CODEC, new SongPayloads.SongRemoved(DESK));
        roundTrip(SongPayloads.SongState.CODEC, new SongPayloads.SongState(DESK, song, leader, SongPayloads.RecPhase.UPLOADING, 7L));
        // 带皮肤的音轨编码后皮肤被丢掉：状态包只带公开元数据
        Song withSkin = song.withTracks(List.of(meta(3, true)));
        ByteBuf buf = Unpooled.buffer();
        SongPayloads.SongState.CODEC.encode(buf, new SongPayloads.SongState(DESK, withSkin, null, SongPayloads.RecPhase.IDLE, 0));
        var back = SongPayloads.SongState.CODEC.decode(buf);
        assertEquals(0, back.song().tracks().get(0).skinPng().length);
        assertEquals("", back.song().tracks().get(0).skinTextures());
        assertEquals(meta(3, false), back.song().tracks().get(0));
    }

    @Test
    void songStateCarriesServerLimits() {
        UUID leader = new UUID(9, 9);
        Song song = Song.create(new UUID(1, 1), leader);
        var limits = new dev.riffcraft.jam.song.SongLimits(12, 120, 8_388_608, 7);
        var st = new SongPayloads.SongState(DESK, song, null, SongPayloads.RecPhase.IDLE, -1L, limits);
        roundTrip(SongPayloads.SongState.CODEC, st);
        ByteBuf buf = Unpooled.buffer();
        SongPayloads.SongState.CODEC.encode(buf, st);
        var back = SongPayloads.SongState.CODEC.decode(buf);
        assertEquals(12, back.limits().maxTracks());
        assertEquals(120, back.limits().maxTrackSeconds());
        assertEquals(8_388_608, back.limits().maxBytesPerSong());
        assertEquals(dev.riffcraft.jam.song.SongLimits.DEFAULTS.maxTracks(),
                new SongPayloads.SongState(DESK, song, null, SongPayloads.RecPhase.IDLE, -1L).maxTracks(), "short form uses defaults");
    }

    @Test
    void songStateRejectsOutOfRangeLimits() {
        UUID leader = new UUID(9, 9);
        Song song = Song.create(new UUID(1, 1), leader);
        var ok = new SongPayloads.SongState(DESK, song, null, SongPayloads.RecPhase.IDLE, -1L);
        ByteBuf good = Unpooled.buffer();
        SongPayloads.SongState.CODEC.encode(good, ok);
        int n = good.readableBytes();
        // 末尾三个 VarInt 是上限：把它们换成越界值
        for (int[] bad : new int[][]{{0, 60, 4194304}, {33, 60, 4194304}, {8, 4, 4194304}, {8, 601, 4194304},
                {8, 60, 65535}, {8, 60, 67108865}}) {
            ByteBuf b = Unpooled.buffer();
            SongPayloads.SongState.CODEC.encode(b, ok);
            b.writerIndex(n - tailLength(ok));
            for (int v : bad) net.minecraft.network.VarInt.write(b, v);
            net.minecraft.network.VarInt.write(b, 0);   // 来源 DESK
            net.minecraft.network.VarInt.write(b, 0);   // 朝向差 0
            assertThrows(io.netty.handler.codec.DecoderException.class, () -> SongPayloads.SongState.CODEC.decode(b),
                    java.util.Arrays.toString(bad));
        }
        assertThrows(IllegalArgumentException.class, () -> new SongPayloads.SongState(DESK, song, null,
                SongPayloads.RecPhase.IDLE, -1L, new dev.riffcraft.jam.song.SongLimits(0, 60, 4194304, 7)));
    }

    private static int tailLength(SongPayloads.SongState st) {
        ByteBuf b = Unpooled.buffer();
        net.minecraft.network.VarInt.write(b, st.maxTracks());
        net.minecraft.network.VarInt.write(b, st.maxTrackSeconds());
        net.minecraft.network.VarInt.write(b, st.maxBytesPerSong());
        net.minecraft.network.VarInt.write(b, st.source().ordinal());
        net.minecraft.network.VarInt.write(b, st.yawDelta());
        return b.readableBytes();
    }

    @Test
    void songStateCarriesSourceAndYawDelta() {
        Song song = Song.create(new UUID(1, 1), new UUID(9, 9));
        var st = new SongPayloads.SongState(DESK, song, null, SongPayloads.RecPhase.IDLE, 5L,
                dev.riffcraft.jam.song.SongLimits.DEFAULTS, dev.riffcraft.api.SongSource.PLAYER, 270);
        roundTrip(SongPayloads.SongState.CODEC, st);
        ByteBuf buf = Unpooled.buffer();
        SongPayloads.SongState.CODEC.encode(buf, st);
        var back = SongPayloads.SongState.CODEC.decode(buf);
        assertEquals(dev.riffcraft.api.SongSource.PLAYER, back.source());
        assertEquals(270, back.yawDelta());
        // 旧构造器默认录音台、朝向差 0
        var old = new SongPayloads.SongState(DESK, song, null, SongPayloads.RecPhase.IDLE, -1L);
        assertEquals(dev.riffcraft.api.SongSource.DESK, old.source());
        assertEquals(0, old.yawDelta());
        // 朝向差只接受 0 / 90 / 180 / 270：把末尾的 270 换成 45
        ByteBuf bad = Unpooled.buffer();
        SongPayloads.SongState.CODEC.encode(bad, st);
        bad.writerIndex(bad.writerIndex() - 2);   // 270 的 VarInt 占 2 字节
        net.minecraft.network.VarInt.write(bad, 45);
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> SongPayloads.SongState.CODEC.decode(bad));
        assertThrows(IllegalArgumentException.class, () -> new SongPayloads.SongState(DESK, song, null,
                SongPayloads.RecPhase.IDLE, -1L, dev.riffcraft.jam.song.SongLimits.DEFAULTS, dev.riffcraft.api.SongSource.DESK, 45));
    }

    @Test
    void songCommandRoundTrips() {
        for (SongPayloads.Op op : SongPayloads.Op.values()) {
            roundTrip(SongPayloads.SongCommand.CODEC, SongPayloads.SongCommand.of(DESK, op));
        }
        roundTrip(SongPayloads.SongCommand.CODEC, new SongPayloads.SongCommand(DESK, SongPayloads.Op.SET_SETTINGS,
                new UUID(4, 4), 140, 16, 0.5f, true, "Name"));
        // 唱片信息（§19）：三个字段拼成一行，比歌名长，单独的上限
        String credits = dev.riffcraft.jam.song.Credits.encode(new dev.riffcraft.jam.song.Credits("a".repeat(32), "p".repeat(32), "n".repeat(64)));
        assertEquals(SongPayloads.MAX_CREDITS_TEXT, credits.length());
        roundTrip(SongPayloads.SongCommand.CODEC, new SongPayloads.SongCommand(DESK, SongPayloads.Op.SET_CREDITS, null, 0, 0, 0f, false, credits));
        assertThrows(RuntimeException.class, () -> SongPayloads.SongCommand.CODEC.encode(Unpooled.buffer(),
                new SongPayloads.SongCommand(DESK, SongPayloads.Op.SET_CREDITS, null, 0, 0, 0, false, credits + "x")));
        assertThrows(RuntimeException.class, () -> SongPayloads.SongCommand.CODEC.encode(Unpooled.buffer(),
                new SongPayloads.SongCommand(DESK, SongPayloads.Op.RENAME, null, 0, 0, 0, false, "x".repeat(49))),
                "rename keeps the 48-char limit");
    }

    @Test
    void songStateCarriesCredits() {
        UUID leader = new UUID(9, 9);
        Song song = Song.create(new UUID(1, 1), leader).withCredits(new dev.riffcraft.jam.song.Credits("Kessoku Band", "Seika", "first take"));
        roundTrip(SongPayloads.SongState.CODEC, new SongPayloads.SongState(DESK, song, null, SongPayloads.RecPhase.IDLE, -1L));
    }

    @Test
    void songCommandRejectsUnknownOp() {
        ByteBuf b = Unpooled.buffer();
        BlockPos.STREAM_CODEC.encode(b, DESK);
        net.minecraft.network.VarInt.write(b, SongPayloads.Op.values().length);
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> SongPayloads.SongCommand.CODEC.decode(b));
        ByteBuf neg = Unpooled.buffer();
        BlockPos.STREAM_CODEC.encode(neg, DESK);
        net.minecraft.network.VarInt.write(neg, -1);
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> SongPayloads.SongCommand.CODEC.decode(neg));
    }

    @Test
    void transferPacketsRoundTrip() {
        var begin = new SongPayloads.TrackUploadBegin(DESK, new UUID(7, 7), 100_000, 4, SHA, 192000, 4000,
                new Vec3(0, 1, 2), 90f, "riffcraft:strat", 1, 2, false, bytes(300, 4), "tex", true);
        roundTrip(SongPayloads.TrackUploadBegin.CODEC, begin);
        roundTrip(SongPayloads.TrackUploadChunk.CODEC, new SongPayloads.TrackUploadChunk(new UUID(7, 7), 3, bytes(30720, 1)));
        roundTrip(SongPayloads.TrackRequest.CODEC, new SongPayloads.TrackRequest(new UUID(1, 2), new UUID(3, 4)));
        roundTrip(SongPayloads.TrackDataBegin.CODEC, new SongPayloads.TrackDataBegin(new UUID(1, 2), new UUID(3, 4), 5000, 1, SHA, 0, bytes(200, 9), "t"));
        roundTrip(SongPayloads.TrackDataChunk.CODEC, new SongPayloads.TrackDataChunk(new UUID(3, 4), 0, bytes(1, 1)));
    }

    @Test
    void uploadBeginEnforcesLimits() {
        var ok = new SongPayloads.TrackUploadBegin(DESK, new UUID(7, 7), 100_000, 4, SHA, 1, 65536,
                Vec3.ZERO, 0, "", 0, 0, false, null, "", false);
        assertNull(ok.problem(new dev.riffcraft.jam.song.SongLimits(8, 60, 100_000, 7)));
        assertNotNull(ok.problem(new dev.riffcraft.jam.song.SongLimits(8, 60, 65536, 7)));
        assertThrows(IllegalArgumentException.class, () -> new SongPayloads.TrackUploadBegin(DESK, new UUID(7, 7), 100_000, 4, SHA, 1, 65537,
                Vec3.ZERO, 0, "", 0, 0, false, null, "", false));
        assertThrows(IllegalArgumentException.class, () -> new SongPayloads.TrackUploadBegin(DESK, new UUID(7, 7), 100_000, 3, SHA, 1, 0,
                Vec3.ZERO, 0, "", 0, 0, false, null, "", false), "3 chunks of 30720 cannot hold 100000");
        assertThrows(IllegalArgumentException.class, () -> new SongPayloads.TrackUploadBegin(DESK, new UUID(7, 7), SongPayloads.MAX_TOTAL_HARD + 1, 4000, SHA, 1, 0,
                Vec3.ZERO, 0, "", 0, 0, false, null, "", false));
    }

    @Test
    void decodersBoundHostileSizesBeforeAllocating() {
        var dce = io.netty.handler.codec.DecoderException.class;
        // 上传块：声明 1 亿字节，后面几乎没有数据
        ByteBuf c = Unpooled.buffer();
        c.writeLong(1); c.writeLong(2);
        net.minecraft.network.VarInt.write(c, 0);
        net.minecraft.network.VarInt.write(c, 100_000_000);
        assertThrows(dce, () -> SongPayloads.TrackUploadChunk.CODEC.decode(c));
        // 状态包：1 亿个成员
        ByteBuf s = Unpooled.buffer();
        BlockPos.STREAM_CODEC.encode(s, DESK);
        s.writeLong(1); s.writeLong(1);
        net.minecraft.network.VarInt.write(s, 0);                // name ""
        net.minecraft.network.VarInt.write(s, 120);
        net.minecraft.network.VarInt.write(s, 4);
        s.writeBoolean(true);
        s.writeLong(1); s.writeLong(1);
        net.minecraft.network.VarInt.write(s, 100_000_000);      // members
        assertThrows(dce, () -> SongPayloads.SongState.CODEC.decode(s));
        // 命令：超长文本
        ByteBuf t = Unpooled.buffer();
        BlockPos.STREAM_CODEC.encode(t, DESK);
        net.minecraft.network.VarInt.write(t, 0);
        t.writeBoolean(false); t.writeInt(0); t.writeInt(0); t.writeFloat(0); t.writeBoolean(false);
        net.minecraft.network.VarInt.write(t, 5000);
        assertThrows(dce, () -> SongPayloads.SongCommand.CODEC.decode(t));
        // 编码侧：歌名 49 个字符
        assertThrows(RuntimeException.class, () -> SongPayloads.SongCommand.CODEC.encode(Unpooled.buffer(),
                new SongPayloads.SongCommand(DESK, SongPayloads.Op.RENAME, null, 0, 0, 0, false, "x".repeat(49))));
        // 开始包：声明的总字节为 2^30
        ByteBuf u = Unpooled.buffer();
        BlockPos.STREAM_CODEC.encode(u, DESK);
        u.writeLong(1); u.writeLong(1);
        net.minecraft.network.VarInt.write(u, 1 << 30);
        net.minecraft.network.VarInt.write(u, 1);
        assertThrows(dce, () -> SongPayloads.TrackUploadBegin.CODEC.decode(u));
    }

    @Test
    void maxSizeUploadPacketsFitVanillaServerboundLimit() {
        String cjk = "\u4e2d";   // 最坏情况：每字符 3 字节
        var begin = new SongPayloads.TrackUploadBegin(DESK, new UUID(7, 7), SongPayloads.MAX_TOTAL_HARD, ChunkAssembler.MAX_CHUNKS, SHA,
                SongPayloads.MAX_SAMPLES, SongPayloads.MAX_TIMELINE_BYTES, new Vec3(1e9, 1e9, 1e9), 1f,
                cjk.repeat(SongPayloads.MAX_ID_STRING), -1, -1, true, bytes(SongPayloads.MAX_SKIN_PNG, 1),
                cjk.repeat(SongPayloads.MAX_SKIN_TEXTURES), true);
        ByteBuf buf = Unpooled.buffer();
        SongPayloads.TrackUploadBegin.CODEC.encode(buf, begin);
        assertTrue(buf.readableBytes() < 32767, "begin " + buf.readableBytes());
        assertEquals(16384, SongPayloads.MAX_SKIN_PNG);
        ByteBuf c = Unpooled.buffer();
        SongPayloads.TrackUploadChunk.CODEC.encode(c, new SongPayloads.TrackUploadChunk(new UUID(1, 1), ChunkAssembler.MAX_CHUNKS - 1, bytes(SongPayloads.CHUNK_BYTES, 1)));
        assertTrue(c.readableBytes() < 32767, "chunk " + c.readableBytes());
    }

    @Test
    void uploadBeginProblemChecksSamplesAgainstMaxTrackSeconds() {
        var t = new SongPayloads.TrackUploadBegin(DESK, new UUID(7, 7), 1000, 1, SHA, 48000 * 10 + 1, 0,
                Vec3.ZERO, 0, "", 0, 0, false, null, "", false);
        assertNotNull(t.problem(new dev.riffcraft.jam.song.SongLimits(8, 10, 1 << 20, 7)));
        assertNull(t.problem(new dev.riffcraft.jam.song.SongLimits(8, 11, 1 << 20, 7)));
    }

    @Test
    void nonFiniteValuesRejectedAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> new SongPayloads.SongCommand(DESK, SongPayloads.Op.VOLUME, null, 0, 0, Float.NaN, false, ""));
        assertThrows(IllegalArgumentException.class, () -> new SongPayloads.TrackUploadBegin(DESK, new UUID(7, 7), 1000, 1, SHA, 1, 0,
                Vec3.ZERO, Float.POSITIVE_INFINITY, "", 0, 0, false, null, "", false));
        assertThrows(IllegalArgumentException.class, () -> new SongPayloads.TrackUploadBegin(DESK, new UUID(7, 7), 1000, 1, SHA, 1, 0,
                new Vec3(Double.NaN, 0, 0), 0, "", 0, 0, false, null, "", false));
        Vec3 o = Vec3.ZERO;
        assertThrows(IllegalArgumentException.class, () -> new TrackMeta(new UUID(1, 1), new UUID(1, 2), "a", SHA, 1, 1, Float.NaN, false, false, o, 0, "", 0, 0, false, null, "", false));
        assertThrows(IllegalArgumentException.class, () -> new TrackMeta(new UUID(1, 1), new UUID(1, 2), "a", SHA, 1, 1, 1f, false, false, o, Float.NaN, "", 0, 0, false, null, "", false));
        assertThrows(IllegalArgumentException.class, () -> new TrackMeta(new UUID(1, 1), new UUID(1, 2), "a", SHA, 1, 1, 1f, false, false, new Vec3(0, Double.POSITIVE_INFINITY, 0), 0, "", 0, 0, false, null, "", false));
    }

    @Test
    void hostileTruncatedBytesAndChunkCountAboveTotal() {
        var dce = io.netty.handler.codec.DecoderException.class;
        ByteBuf t = Unpooled.buffer();
        t.writeLong(1); t.writeLong(2);
        net.minecraft.network.VarInt.write(t, 0);
        net.minecraft.network.VarInt.write(t, 100);
        t.writeBytes(new byte[10]);                            // 声明 100 字节只给 10
        assertThrows(dce, () -> SongPayloads.TrackUploadChunk.CODEC.decode(t));
        ByteBuf b = Unpooled.buffer();
        BlockPos.STREAM_CODEC.encode(b, DESK);
        b.writeLong(1); b.writeLong(1);
        net.minecraft.network.VarInt.write(b, 10);             // total
        net.minecraft.network.VarInt.write(b, 11);             // chunkCount > total
        Utf8String.write(b, SHA, 64);
        net.minecraft.network.VarInt.write(b, 1);              // samples
        net.minecraft.network.VarInt.write(b, 0);              // timeline
        b.writeDouble(0); b.writeDouble(0); b.writeDouble(0);
        b.writeFloat(0);
        Utf8String.write(b, "", 64);
        b.writeInt(0); b.writeInt(0); b.writeBoolean(false);
        net.minecraft.network.VarInt.write(b, 0);
        Utf8String.write(b, "", 2048);
        b.writeBoolean(false);
        assertThrows(dce, () -> SongPayloads.TrackUploadBegin.CODEC.decode(b));
    }

    // ───────────── J3 刻录机导出 ─────────────

    @Test
    void discPacketsRoundTrip() {
        UUID id = new UUID(5, 6);
        String sha = "ab".repeat(32);
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.DiscExportRequest.CODEC,
                new dev.riffcraft.jam.disc.DiscPayloads.DiscExportRequest(new BlockPos(-3, 70, 9)));
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin.CODEC,
                new dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin(id, 70000, 3, sha));
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.DiscExportChunk.CODEC,
                new dev.riffcraft.jam.disc.DiscPayloads.DiscExportChunk(id, 2, bytes(SongPayloads.CHUNK_BYTES, 7)));
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.DiscLabelColor.CODEC, new dev.riffcraft.jam.disc.DiscPayloads.DiscLabelColor(15));
    }

    @Test
    void discPacketsRejectHostileValues() {
        var chunk = dev.riffcraft.jam.disc.DiscPayloads.DiscExportChunk.CODEC;
        // 块大于 30 KB：解码前就拒绝
        ByteBuf b = Unpooled.buffer();
        b.writeLong(1);
        b.writeLong(2);
        net.minecraft.network.VarInt.write(b, 0);
        net.minecraft.network.VarInt.write(b, SongPayloads.CHUNK_BYTES + 1);
        b.writeBytes(new byte[SongPayloads.CHUNK_BYTES + 1]);
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> chunk.decode(b));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscExportChunk(
                new UUID(1, 2), 0, new byte[SongPayloads.CHUNK_BYTES + 1]));
        String sha = "ab".repeat(32);
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin(
                new UUID(1, 2), 100, 0, sha));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin(
                new UUID(1, 2), 100_000, 2, sha), "2 chunks cannot hold 100 000 bytes");
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin(
                new UUID(1, 2), SongPayloads.MAX_TOTAL_HARD + 1, 4000, sha));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscExportBegin(
                new UUID(1, 2), 100, 1, "xyz"));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscLabelColor(16));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscLabelColor(-1));
    }

    // ───────────── J3 导入（Task 12） ─────────────

    @Test
    void importPacketsRoundTrip() {
        UUID id = new UUID(5, 6);
        String sha = "cd".repeat(32);
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin.CODEC,
                new dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin(new BlockPos(4, 65, -8), id, 70000, 3, sha));
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.DiscImportChunk.CODEC,
                new dev.riffcraft.jam.disc.DiscPayloads.DiscImportChunk(id, 2, bytes(SongPayloads.CHUNK_BYTES, 9)));
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.BurnerState.CODEC,
                new dev.riffcraft.jam.disc.DiscPayloads.BurnerState(new BlockPos(1, 2, 3), true, 59_000, 7, 8, 60, 4194304));
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.BurnerState.CODEC,
                new dev.riffcraft.jam.disc.DiscPayloads.BurnerState(new BlockPos(1, 2, 3), false, 0, 0, 32, 600, 67108864));
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.DiscImportResult.CODEC,
                new dev.riffcraft.jam.disc.DiscPayloads.DiscImportResult(id, false, "riffcraft.riffsong.error.track_limit", "8"));
        roundTrip(dev.riffcraft.jam.disc.DiscPayloads.DiscImportResult.CODEC,
                new dev.riffcraft.jam.disc.DiscPayloads.DiscImportResult(id, true, "riffcraft.disc.import.done", "Song"));
    }

    @Test
    void importPacketsRejectHostileValues() {
        UUID id = new UUID(1, 2);
        String sha = "ab".repeat(32);
        BlockPos at = new BlockPos(0, 0, 0);
        // Begin：和导出一样，块数装不下总字节、总字节超硬上限、哈希不是 64 位十六进制都拒绝
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin(at, id, 100_000, 2, sha));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin(
                at, id, SongPayloads.MAX_TOTAL_HARD + 1, 4000, sha));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin(at, id, 100, 1, "xyz"));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscImportBegin(at, id, 0, 1, sha));
        // 块：大于 30 KB 在解码前拒绝
        ByteBuf b = Unpooled.buffer();
        b.writeLong(1);
        b.writeLong(2);
        net.minecraft.network.VarInt.write(b, 0);
        net.minecraft.network.VarInt.write(b, SongPayloads.CHUNK_BYTES + 1);
        b.writeBytes(new byte[SongPayloads.CHUNK_BYTES + 1]);
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> dev.riffcraft.jam.disc.DiscPayloads.DiscImportChunk.CODEC.decode(b));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.DiscImportChunk(id, 0, new byte[0]));
        // BurnerState：数字都在设置允许的范围内
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.BurnerState(at, true, -1, 1, 8, 60, 4194304));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.BurnerState(at, true, 0, 1001, 8, 60, 4194304));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.BurnerState(at, true, 0, 1, 33, 60, 4194304));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.BurnerState(at, true, 0, 1, 8, 601, 4194304));
        assertThrows(IllegalArgumentException.class, () -> new dev.riffcraft.jam.disc.DiscPayloads.BurnerState(at, true, 0, 1, 8, 60, 67108865));
        // Result：过长的键 / 参数在解码时拒绝（不是截断）
        ByteBuf r = Unpooled.buffer();
        r.writeLong(1);
        r.writeLong(2);
        r.writeBoolean(false);
        net.minecraft.network.VarInt.write(r, 100_000);
        r.writeBytes(new byte[64]);
        assertThrows(io.netty.handler.codec.DecoderException.class, () -> dev.riffcraft.jam.disc.DiscPayloads.DiscImportResult.CODEC.decode(r));
    }
}
