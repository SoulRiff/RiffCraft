package dev.riffcraft.net;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.block.AmpHeadBlockEntity;
import dev.riffcraft.item.PedalItem;
import dev.riffcraft.item.PedalSettings;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class ModNetwork {
    private ModNetwork() {}

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1");
        r.playToServer(AmpParam.TYPE, AmpParam.CODEC, ModNetwork::handleAmp);
        r.playToServer(PedalParam.TYPE, PedalParam.CODEC, ModNetwork::handlePedal);
        r.playToServer(PlayState.TYPE, PlayState.CODEC, ModNetwork::handlePlayState);
        r.playToServer(Stomp.TYPE, Stomp.CODEC, ModNetwork::handleStomp);
        r.playToServer(PedalBlockParam.TYPE, PedalBlockParam.CODEC, ModNetwork::handlePedalBlock);
        r.playToServer(BoardPedalParam.TYPE, BoardPedalParam.CODEC, ModNetwork::handleBoardPedal);
        r.playToClient(PlayStateUpdate.TYPE, PlayStateUpdate.CODEC, ModNetwork::handlePlayStateUpdate);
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

    private static void handlePedalBlock(PedalBlockParam msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            Player p = ctx.player();
            if (p.distanceToSqr(msg.pos().getCenter()) > 64) return;
            if (!(p.level().getBlockEntity(msg.pos()) instanceof dev.riffcraft.block.PedalBlockEntity be)) return;
            if (msg.index() < 0) be.toggle(); else be.setKnob(msg.index(), msg.value());
        });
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

    private static void handleBoardPedal(BoardPedalParam msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            Player p = ctx.player();
            if (p.distanceToSqr(msg.pos().getCenter()) > 64) return;
            if (!(p.level().getBlockEntity(msg.pos()) instanceof dev.riffcraft.block.PedalboardBlockEntity be)) return;
            be.setSlotKnob(msg.slot(), msg.index(), msg.value());
        });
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

    private static void handleStomp(Stomp msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            Player p = ctx.player();
            // 只在玩家所在维度查找，所以维度一定相同
            if (!p.level().isLoaded(msg.pos())) return;
            boolean guitar = p.getOffhandItem().getItem() instanceof dev.riffcraft.item.GuitarItem;
            if (p.level().getBlockEntity(msg.pos()) instanceof dev.riffcraft.block.PedalBlockEntity pedal) {
                if (StompRules.valid(p.distanceToSqr(msg.pos().getCenter()), 0, 1, true, p.isSpectator(), guitar)) pedal.toggle();
                return;
            }
            if (!(p.level().getBlockEntity(msg.pos()) instanceof dev.riffcraft.block.PedalboardBlockEntity be)) return;
            if (!StompRules.valid(p.distanceToSqr(msg.pos().getCenter()), msg.slot(), be.inventory().getSlots(), true, p.isSpectator(), guitar)) return;
            be.toggleSlot(msg.slot());
        });
    }

    /** 每个玩家一个限速器（玩家下线后随 WeakHashMap 回收）。 */
    private static final java.util.Map<Player, RateLimiter> PLAY_STATE_LIMIT = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static void handlePlayState(PlayState msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            Player p = ctx.player();
            if (!PLAY_STATE_LIMIT.computeIfAbsent(p, k -> new RateLimiter(25, 1000)).allow(System.currentTimeMillis())) return;
            byte level = (byte) Math.max(0, Math.min(15, msg.level()));
            StringWear.update(p, msg.playing(), level);          // 服务器按演奏状态磨损琴弦
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new dev.riffcraft.api.event.GuitarPlayStateEvent(p, msg.playing(), level));
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayersTrackingEntity(p,
                    new PlayStateUpdate(p.getId(), msg.playing(), level));
        });
    }

    private static void handlePlayStateUpdate(PlayStateUpdate msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> dev.riffcraft.client.play.RemoteStates.update(msg.entityId(), msg.playing(), msg.level()));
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

    private static void handleAmp(AmpParam msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            Player p = ctx.player();
            if (p.distanceToSqr(msg.pos().getCenter()) > 100) return;
            if (p.level().getBlockEntity(msg.pos()) instanceof AmpHeadBlockEntity amp) {
                amp.setParam(msg.index(), msg.value());
            }
        });
    }

    private static void handlePedal(PedalParam msg, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            Player p = ctx.player();
            ItemStack stack = p.getItemInHand(msg.mainHand() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND);
            if (!(stack.getItem() instanceof PedalItem pedal)) return;
            PedalSettings s = PedalItem.settings(stack);
            PedalSettings next = msg.index() < 0 ? s.withOn(!s.on()) : s.withKnob(msg.index(), msg.value(), pedal.type());
            stack.set(ModRegistry.PEDAL_SETTINGS.get(), next);
        });
    }
}
