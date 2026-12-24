package dev.riffcraft.net;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.block.AmpHeadBlockEntity;
import dev.riffcraft.item.PedalItem;
import dev.riffcraft.jam.disc.DiscClientSink;
import dev.riffcraft.jam.disc.DiscPayloads;
import dev.riffcraft.jam.disc.DiscServerSink;
import dev.riffcraft.item.PedalSettings;
import dev.riffcraft.jam.net.SongClientSink;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongServerSink;
import dev.riffcraft.platform.Network;
import dev.riffcraft.platform.Platform;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

public final class ModNetwork {
    private ModNetwork() {}

    public static void register(Network n) {
        n.toServer(AmpParam.TYPE, AmpParam.CODEC, ModNetwork::handleAmp);
        n.toServer(PedalParam.TYPE, PedalParam.CODEC, ModNetwork::handlePedal);
        n.toServer(PlayState.TYPE, PlayState.CODEC, ModNetwork::handlePlayState);
        // 新手指南里程碑：可选频道，旧服务器没有它也能连
        n.toServerOptional(Milestone.TYPE, Milestone.CODEC, ModNetwork::handleMilestone);
        n.toServer(Stomp.TYPE, Stomp.CODEC, ModNetwork::handleStomp);
        n.toServer(PedalBlockParam.TYPE, PedalBlockParam.CODEC, ModNetwork::handlePedalBlock);
        n.toServer(BoardPedalParam.TYPE, BoardPedalParam.CODEC, ModNetwork::handleBoardPedal);
        n.toClient(PlayStateUpdate.TYPE, PlayStateUpdate.CODEC, ModNetwork::handlePlayStateUpdate);
        // 实时音频（0.1.1）：可选频道，0.1.0 与 0.1.1 能互相连接，只是实时音频只在两边都是 0.1.1 时才有
        n.toServerOptional(dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioUp.TYPE, dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioUp.CODEC,
                dev.riffcraft.jam.net.LiveAudioRelay::onPacket);
        n.toClientOptional(dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioDown.TYPE, dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioDown.CODEC,
                dev.riffcraft.jam.net.LiveAudioRelay::onClientPacket);
        n.toClientOptional(dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioConfig.TYPE, dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioConfig.CODEC,
                dev.riffcraft.jam.net.LiveAudioRelay::onClientConfig);
        // J2 时钟同步：同样是可选频道，没有它的旧客户端/服务器照样能连
        n.toServerOptional(ClockPing.TYPE, ClockPing.CODEC, ModNetwork::handleClockPing);
        n.toClientOptional(ClockPong.TYPE, ClockPong.CODEC, ModNetwork::handleClockPong);
        // J2 录音台：同样可选；处理交给 SongServerSink / SongClientSink（Task 5 装上真正的实现）
        n.toServerOptional(SongPayloads.SongCommand.TYPE, SongPayloads.SongCommand.CODEC,
                (m, p) -> SongServerSink.current().onCommand(m, p));
        n.toServerOptional(SongPayloads.TrackUploadBegin.TYPE, SongPayloads.TrackUploadBegin.CODEC,
                (m, p) -> SongServerSink.current().onUploadBegin(m, p));
        n.toServerOptional(SongPayloads.TrackUploadChunk.TYPE, SongPayloads.TrackUploadChunk.CODEC,
                (m, p) -> SongServerSink.current().onUploadChunk(m, p));
        n.toServerOptional(SongPayloads.TrackRequest.TYPE, SongPayloads.TrackRequest.CODEC,
                (m, p) -> SongServerSink.current().onTrackRequest(m, p));
        n.toClientOptional(SongPayloads.SongState.TYPE, SongPayloads.SongState.CODEC,
                m -> SongClientSink.current().onState(m));
        n.toClientOptional(SongPayloads.SongRemoved.TYPE, SongPayloads.SongRemoved.CODEC,
                m -> SongClientSink.current().onRemoved(m));
        n.toClientOptional(SongPayloads.TrackDataBegin.TYPE, SongPayloads.TrackDataBegin.CODEC,
                m -> SongClientSink.current().onDataBegin(m));
        n.toClientOptional(SongPayloads.TrackDataChunk.TYPE, SongPayloads.TrackDataChunk.CODEC,
                m -> SongClientSink.current().onDataChunk(m));
        // 自由站位录音：接入声明（C2S）和预留位状态（S2C），同样可选
        n.toServerOptional(SongPayloads.DeskLink.TYPE, SongPayloads.DeskLink.CODEC,
                (m, p) -> SongServerSink.current().onDeskLink(m, p));
        n.toServerOptional(SongPayloads.MoveProjection.TYPE, SongPayloads.MoveProjection.CODEC,
                (m, p) -> SongServerSink.current().onMoveProjection(m, p));
        n.toServerOptional(SongPayloads.EjectDisc.TYPE, SongPayloads.EjectDisc.CODEC,
                (m, p) -> SongServerSink.current().onEjectDisc(m, p));
        n.toClientOptional(SongPayloads.PlayerOffsets.TYPE, SongPayloads.PlayerOffsets.CODEC,
                m -> SongClientSink.current().onPlayerOffsets(m));
        n.toClientOptional(SongPayloads.ArmState.TYPE, SongPayloads.ArmState.CODEC,
                m -> SongClientSink.current().onArmState(m));
        // J3 刻录机：导出（服务器分块下发 .riffsong）和 §19 标签颜色；可选频道
        n.toServerOptional(DiscPayloads.DiscExportRequest.TYPE, DiscPayloads.DiscExportRequest.CODEC,
                (m, p) -> DiscServerSink.current().onExportRequest(m, p));
        n.toServerOptional(DiscPayloads.DiscLabelColor.TYPE, DiscPayloads.DiscLabelColor.CODEC,
                (m, p) -> DiscServerSink.current().onLabelColor(m, p));
        n.toClientOptional(DiscPayloads.DiscExportBegin.TYPE, DiscPayloads.DiscExportBegin.CODEC,
                m -> DiscClientSink.current().onExportBegin(m));
        n.toClientOptional(DiscPayloads.DiscExportChunk.TYPE, DiscPayloads.DiscExportChunk.CODEC,
                m -> DiscClientSink.current().onExportChunk(m));
        // J3 刻录机导入：客户端分块上传 .riffsong，服务器回刻录机状态和导入结果；同样可选
        n.toServerOptional(DiscPayloads.DiscImportBegin.TYPE, DiscPayloads.DiscImportBegin.CODEC,
                (m, p) -> DiscServerSink.current().onImportBegin(m, p));
        n.toServerOptional(DiscPayloads.DiscImportChunk.TYPE, DiscPayloads.DiscImportChunk.CODEC,
                (m, p) -> DiscServerSink.current().onImportChunk(m, p));
        n.toClientOptional(DiscPayloads.BurnerState.TYPE, DiscPayloads.BurnerState.CODEC,
                m -> DiscClientSink.current().onBurnerState(m));
        n.toClientOptional(DiscPayloads.DiscImportResult.TYPE, DiscPayloads.DiscImportResult.CODEC,
                m -> DiscClientSink.current().onImportResult(m));
    }

    /** 客户端 → 服务端：时钟同步 ping，带发出时的本机 nanoTime（服务器原样带回）。 */
    public record ClockPing(long clientNanos) implements CustomPacketPayload {
        public static final Type<ClockPing> TYPE = new Type<>(RiffCraft.id("clock_ping"));
        public static final StreamCodec<ByteBuf, ClockPing> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, ClockPing::clientNanos,
                ClockPing::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 服务端 → 客户端：回 ping，带服务器单调毫秒（System.nanoTime() / 10⁶）。 */
    public record ClockPong(long clientNanos, long serverMs) implements CustomPacketPayload {
        public static final Type<ClockPong> TYPE = new Type<>(RiffCraft.id("clock_pong"));
        public static final StreamCodec<ByteBuf, ClockPong> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, ClockPong::clientNanos,
                ByteBufCodecs.VAR_LONG, ClockPong::serverMs,
                ClockPong::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 每个玩家每秒最多回 4 个 pong。 */
    private static final java.util.Map<Player, RateLimiter> CLOCK_PING_LIMIT = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static void handleClockPing(ClockPing msg, ServerPlayer p) {
        if (!CLOCK_PING_LIMIT.computeIfAbsent(p, k -> new RateLimiter(4, 1000)).allow(System.currentTimeMillis())) return;
        if (!Platform.get().network().canSend(p, ClockPong.TYPE)) return;
        Platform.get().network().sendToPlayer(p, new ClockPong(msg.clientNanos(), System.nanoTime() / 1_000_000));
    }

    private static void handleClockPong(ClockPong msg) {
        dev.riffcraft.jam.clock.ClockClient.onPong(msg);
    }

    /** 客户端 → 服务端：我是否在演奏、当前电平（0～15）。 */
    public record PlayState(boolean playing, byte level) implements CustomPacketPayload {
        public static final Type<PlayState> TYPE = new Type<>(RiffCraft.id("play_state"));
        public static final StreamCodec<ByteBuf, PlayState> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, PlayState::playing,
                ByteBufCodecs.BYTE, PlayState::level,
                PlayState::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 客户端 → 服务端：新手指南里程碑上报（只接受白名单里的 id）。 */
    public record Milestone(String id) implements CustomPacketPayload {
        public static final Type<Milestone> TYPE = new Type<>(RiffCraft.id("milestone"));
        public static final StreamCodec<ByteBuf, Milestone> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(32), Milestone::id,
                Milestone::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 服务端 → 附近客户端：某个玩家的演奏状态。 */
    public record PlayStateUpdate(int entityId, boolean playing, byte level) implements CustomPacketPayload {
        public static final Type<PlayStateUpdate> TYPE = new Type<>(RiffCraft.id("play_state_update"));
        public static final StreamCodec<ByteBuf, PlayStateUpdate> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, PlayStateUpdate::entityId,
                ByteBufCodecs.BOOL, PlayStateUpdate::playing,
                ByteBufCodecs.BYTE, PlayStateUpdate::level,
                PlayStateUpdate::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 调节放在地上的效果器；index = -1 表示切换开关。 */
    public record PedalBlockParam(BlockPos pos, int index, float value) implements CustomPacketPayload {
        public static final Type<PedalBlockParam> TYPE = new Type<>(RiffCraft.id("pedal_block_param"));
        public static final StreamCodec<ByteBuf, PedalBlockParam> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, PedalBlockParam::pos,
                ByteBufCodecs.VAR_INT, PedalBlockParam::index,
                ByteBufCodecs.FLOAT, PedalBlockParam::value,
                PedalBlockParam::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    private static void handlePedalBlock(PedalBlockParam msg, ServerPlayer p) {
        if (p.distanceToSqr(msg.pos().getCenter()) > 64) return;
        if (!(p.level().getBlockEntity(msg.pos()) instanceof dev.riffcraft.block.PedalBlockEntity be)) return;
        if (msg.index() < 0) be.toggle(); else be.setKnob(msg.index(), msg.value());
    }

    /** 客户端 → 服务端：调效果器板某个槽位效果器的旋钮（index < 0 = 切开关）。 */
    public record BoardPedalParam(BlockPos pos, int slot, int index, float value) implements CustomPacketPayload {
        public static final Type<BoardPedalParam> TYPE = new Type<>(RiffCraft.id("board_pedal_param"));
        public static final StreamCodec<ByteBuf, BoardPedalParam> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, BoardPedalParam::pos,
                ByteBufCodecs.VAR_INT, BoardPedalParam::slot,
                ByteBufCodecs.VAR_INT, BoardPedalParam::index,
                ByteBufCodecs.FLOAT, BoardPedalParam::value,
                BoardPedalParam::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    private static void handleBoardPedal(BoardPedalParam msg, ServerPlayer p) {
        if (p.distanceToSqr(msg.pos().getCenter()) > 64) return;
        if (!(p.level().getBlockEntity(msg.pos()) instanceof dev.riffcraft.block.PedalboardBlockEntity be)) return;
        be.setSlotKnob(msg.slot(), msg.index(), msg.value());
    }

    /** 踩钉：切换效果器板某个槽位（或地上效果器）的开关。 */
    public record Stomp(BlockPos pos, int slot) implements CustomPacketPayload {
        public static final Type<Stomp> TYPE = new Type<>(RiffCraft.id("stomp"));
        public static final StreamCodec<ByteBuf, Stomp> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, Stomp::pos,
                ByteBufCodecs.VAR_INT, Stomp::slot,
                Stomp::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    private static void handleStomp(Stomp msg, ServerPlayer p) {
        // 只在玩家所在维度查找，所以维度一定相同
        if (!p.level().isLoaded(msg.pos())) return;
        boolean guitar = p.getOffhandItem().getItem() instanceof dev.riffcraft.item.GuitarItem;
        if (p.level().getBlockEntity(msg.pos()) instanceof dev.riffcraft.block.PedalBlockEntity pedal) {
            if (StompRules.valid(p.distanceToSqr(msg.pos().getCenter()), 0, 1, true, p.isSpectator(), guitar)) pedal.toggle();
            return;
        }
        if (!(p.level().getBlockEntity(msg.pos()) instanceof dev.riffcraft.block.PedalboardBlockEntity be)) return;
        if (!StompRules.valid(p.distanceToSqr(msg.pos().getCenter()), msg.slot(), be.inventory().getContainerSize(), true, p.isSpectator(), guitar)) return;
        be.toggleSlot(msg.slot());
    }

    /** 每个玩家一个限速器（玩家下线后随 WeakHashMap 回收）。 */
    private static final java.util.Map<Player, RateLimiter> PLAY_STATE_LIMIT = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static void handlePlayState(PlayState msg, ServerPlayer p) {
        if (!PLAY_STATE_LIMIT.computeIfAbsent(p, k -> new RateLimiter(25, 1000)).allow(System.currentTimeMillis())) return;
        byte level = (byte) Math.max(0, Math.min(15, msg.level()));
        StringWear.update(p, msg.playing(), level);          // 服务器按演奏状态磨损琴弦
        dev.riffcraft.api.event.RiffEvents.PLAY_STATE.post(new dev.riffcraft.api.event.GuitarPlayStateEvent(p, msg.playing(), level));
        Platform.get().network().sendToTracking(p, new PlayStateUpdate(p.getId(), msg.playing(), level));
        if (dev.riffcraft.guide.Milestones.firstNote(msg.playing(), level, dev.riffcraft.jam.net.LiveAudioRelay.heldOk(p))) dev.riffcraft.guide.Milestones.grant(p, dev.riffcraft.guide.Milestones.FIRST_NOTE);
    }

    /** 客户端上报的里程碑：白名单、限速、手持吉他都过了才发放，否则静默忽略。 */
    private static void handleMilestone(Milestone msg, ServerPlayer p) {
        if (dev.riffcraft.guide.Milestones.GATE.accept(p.getUUID(), msg.id(),
                dev.riffcraft.jam.net.LiveAudioRelay.heldOk(p), System.currentTimeMillis())) {
            dev.riffcraft.guide.Milestones.grant(p, msg.id());
        }
    }

    private static void handlePlayStateUpdate(PlayStateUpdate msg) {
        dev.riffcraft.client.play.RemoteStates.update(msg.entityId(), msg.playing(), msg.level());
    }

    /** 调节箱头旋钮。 */
    public record AmpParam(BlockPos pos, int index, float value) implements CustomPacketPayload {
        public static final Type<AmpParam> TYPE = new Type<>(RiffCraft.id("amp_param"));
        public static final StreamCodec<ByteBuf, AmpParam> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, AmpParam::pos,
                ByteBufCodecs.VAR_INT, AmpParam::index,
                ByteBufCodecs.FLOAT, AmpParam::value,
                AmpParam::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** 调节手中效果器的旋钮；index = -1 表示切换开关。 */
    public record PedalParam(boolean mainHand, int index, float value) implements CustomPacketPayload {
        public static final Type<PedalParam> TYPE = new Type<>(RiffCraft.id("pedal_param"));
        public static final StreamCodec<ByteBuf, PedalParam> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, PedalParam::mainHand,
                ByteBufCodecs.VAR_INT, PedalParam::index,
                ByteBufCodecs.FLOAT, PedalParam::value,
                PedalParam::new);

        @Override
        public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    private static void handleAmp(AmpParam msg, ServerPlayer p) {
        if (p.distanceToSqr(msg.pos().getCenter()) > 100) return;
        if (p.level().getBlockEntity(msg.pos()) instanceof AmpHeadBlockEntity amp) {
            amp.setParam(msg.index(), msg.value());
        }
    }

    private static void handlePedal(PedalParam msg, ServerPlayer p) {
        ItemStack stack = p.getItemInHand(msg.mainHand() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND);
        if (!(stack.getItem() instanceof PedalItem pedal)) return;
        PedalSettings s = PedalItem.settings(stack);
        PedalSettings next = msg.index() < 0 ? s.withOn(!s.on()) : s.withKnob(msg.index(), msg.value(), pedal.type());
        stack.set(ModRegistry.PEDAL_SETTINGS.get(), next);
    }
}
