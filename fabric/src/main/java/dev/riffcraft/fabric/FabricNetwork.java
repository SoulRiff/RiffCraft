package dev.riffcraft.fabric;

import dev.riffcraft.platform.Network;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * PayloadTypeRegistry + ServerPlayNetworking / ClientPlayNetworking。
 * Fabric API 1.20.5+ 的 play 处理函数本身就在主线程（服务器线程 / 渲染线程）上调用，不需要再切线程。
 * 客户端接收与发送只在客户端入口里接上（{@link RiffCraftFabricClient}），这里不直接引用客户端类。
 */
final class FabricNetwork implements Network {
    /** 登记到客户端的处理函数，等客户端入口统一调 ClientPlayNetworking.registerGlobalReceiver。 */
    record ClientReceiver<P extends CustomPacketPayload>(Type<P> type, Consumer<P> handler) {}

    final List<ClientReceiver<?>> clientReceivers = new ArrayList<>();
    Consumer<CustomPacketPayload> clientSender = p -> {
        throw new IllegalStateException("sendToServer called without a client");
    };

    @Override
    public <P extends CustomPacketPayload> void toServer(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                         BiConsumer<P, ServerPlayer> handler) {
        PayloadTypeRegistry.playC2S().register(type, codec);
        ServerPlayNetworking.registerGlobalReceiver(type, (msg, ctx) -> handler.accept(msg, ctx.player()));
    }

    @Override
    public <P extends CustomPacketPayload> void toClient(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                         Consumer<P> handler) {
        PayloadTypeRegistry.playS2C().register(type, codec);
        clientReceivers.add(new ClientReceiver<>(type, handler));
    }

    /** 客户端入口接上 ClientPlayNetworking::canSend；专用服务器上一直是 false。 */
    java.util.function.Predicate<Type<?>> clientCanSend = t -> false;

    // Fabric 的频道本来就是可选的（缺频道不会断开），toServerOptional / toClientOptional 用接口里的默认实现即可

    @Override public boolean canSend(ServerPlayer player, Type<?> type) { return ServerPlayNetworking.canSend(player, type); }

    @Override public boolean serverAccepts(Type<?> type) { return clientCanSend.test(type); }

    @Override public void sendToServer(CustomPacketPayload payload) { clientSender.accept(payload); }

    @Override public void sendToTracking(Entity entity, CustomPacketPayload payload) {
        for (ServerPlayer p : PlayerLookup.tracking(entity)) {
            if (p != entity) ServerPlayNetworking.send(p, payload);
        }
    }
}
