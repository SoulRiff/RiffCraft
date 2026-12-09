package dev.riffcraft.platform.neoforge;

import dev.riffcraft.net.ModNetwork;
import dev.riffcraft.platform.Network;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** NeoForge 的 PayloadRegistrar / PacketDistributor 实现。 */
final class NeoForgeNetwork implements Network {
    private static final String PROTOCOL_VERSION = "1";
    private PayloadRegistrar registrar;

    /** 挂在模组总线的 RegisterPayloadHandlersEvent 上：登记期间持有 registrar。 */
    void onRegister(RegisterPayloadHandlersEvent event) {
        registrar = event.registrar(PROTOCOL_VERSION);
        try {
            ModNetwork.register(this);
        } finally {
            registrar = null;
        }
    }

    @Override
    public <P extends CustomPacketPayload> void toServer(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                         BiConsumer<P, ServerPlayer> handler) {
        registrar.playToServer(type, codec,
                (msg, ctx) -> ctx.enqueueWork(() -> handler.accept(msg, (ServerPlayer) ctx.player())));
    }

    @Override
    public <P extends CustomPacketPayload> void toClient(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                         Consumer<P> handler) {
        registrar.playToClient(type, codec, (msg, ctx) -> ctx.enqueueWork(() -> handler.accept(msg)));
    }

    @Override
    public <P extends CustomPacketPayload> void toServerOptional(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                                 BiConsumer<P, ServerPlayer> handler) {
        registrar.optional().playToServer(type, codec,
                (msg, ctx) -> ctx.enqueueWork(() -> handler.accept(msg, (ServerPlayer) ctx.player())));
    }

    @Override
    public <P extends CustomPacketPayload> void toClientOptional(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                                 Consumer<P> handler) {
        registrar.optional().playToClient(type, codec, (msg, ctx) -> ctx.enqueueWork(() -> handler.accept(msg)));
    }

    @Override public boolean canSend(ServerPlayer player, Type<?> type) {
        return player.connection != null && player.connection.hasChannel(type);
    }

    @Override public boolean serverAccepts(Type<?> type) { return ClientSide.hasChannel(type); }

    /** 只在客户端调用（专用服务器上不会加载这个类）。 */
    private static final class ClientSide {
        static boolean hasChannel(Type<?> type) {
            var c = net.minecraft.client.Minecraft.getInstance().getConnection();
            return c != null && c.hasChannel(type);
        }
    }

    @Override public void sendToServer(CustomPacketPayload payload) { PacketDistributor.sendToServer(payload); }

    @Override public void sendToTracking(Entity entity, CustomPacketPayload payload) {
        PacketDistributor.sendToPlayersTrackingEntity(entity, payload);
    }
}
