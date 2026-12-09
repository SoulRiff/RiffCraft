package dev.riffcraft.platform;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** 网络包登记与发送。登记只在加载器的登记时机调用；处理函数一律在主线程执行（实现负责切线程）。 */
public interface Network {
    <P extends CustomPacketPayload> void toServer(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                  BiConsumer<P, ServerPlayer> handler);

    <P extends CustomPacketPayload> void toClient(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                  Consumer<P> handler);

    /** 同 {@link #toServer}，但频道可选：对方没有这个频道也能连上（NeoForge 默认要求两边都有）。 */
    default <P extends CustomPacketPayload> void toServerOptional(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                          BiConsumer<P, ServerPlayer> handler) {
        toServer(type, codec, handler);
    }

    /** 同 {@link #toClient}，但频道可选。 */
    default <P extends CustomPacketPayload> void toClientOptional(Type<P> type, StreamCodec<? super RegistryFriendlyByteBuf, P> codec,
                                                          Consumer<P> handler) {
        toClient(type, codec, handler);
    }

    /** 服务端：这个玩家的客户端有没有这个频道（可选频道发之前要先问）。 */
    boolean canSend(ServerPlayer player, Type<?> type);

    /** 客户端：当前连接的服务器有没有这个频道（没有连接时为 false）。 */
    boolean serverAccepts(Type<?> type);

    /** 客户端 → 服务端。 */
    void sendToServer(CustomPacketPayload payload);

    /** 服务端 → 指定玩家（原版自定义负载包，两个加载器通用）。 */
    default void sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
        player.connection.send(new net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket(payload));
    }

    /** 服务端 → 正在追踪该实体的玩家（不含实体自己）。 */
    void sendToTracking(Entity entity, CustomPacketPayload payload);
}
