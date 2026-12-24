package dev.riffcraft.fabric;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.item.CableItem;
import dev.riffcraft.net.ModNetwork;
import dev.riffcraft.platform.CommonHooks;
import dev.riffcraft.platform.Platform;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;

/** Fabric 入口：通用初始化（立即注册）+ 网络 + 服务端事件。 */
public final class RiffCraftFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        // 先让附属模组的 "riffcraft" 入口跑完（addAmpBlock 等），再注册——Fabric 的初始化顺序没有保证
        dev.riffcraft.api.AddonBootstrap.run(
                () -> net.fabricmc.loader.api.FabricLoader.getInstance().getEntrypoints("riffcraft", dev.riffcraft.api.RiffCraftAddon.class),
                RiffCraft::init);
        ModNetwork.register(Platform.get().network());

        // NeoForge PlayerTickEvent.Post → 每个服务端玩家 tick 末尾（世界 tick 之后、同一服务器 tick 内）
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (var p : server.getPlayerList().getPlayers()) CommonHooks.onPlayerTick(p);
            CommonHooks.onServerTick(server);
        });
        // NeoForge ServerAboutToStartEvent（世界载入之前）/ ServerStoppedEvent
        ServerLifecycleEvents.SERVER_STARTING.register(CommonHooks::onServerStarting);
        ServerLifecycleEvents.SERVER_STOPPED.register(CommonHooks::onServerStopped);
        // NeoForge PlayerLoggedInEvent（配置阶段已协商完频道，canSend 可用）
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> CommonHooks.onPlayerLogin(handler.getPlayer()));
        // NeoForge PlayerLoggedOutEvent
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> CommonHooks.onPlayerLogout(handler.getPlayer()));

        // NeoForge 的 IItemExtension.onItemUseFirst：在方块自己的 use 之前给连接线插插口的机会
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            var stack = player.getItemInHand(hand);
            if (player.isSpectator() || !(stack.getItem() instanceof CableItem cable)) return InteractionResult.PASS;
            return cable.onItemUseFirst(stack, new UseOnContext(player, hand, hit));
        });
    }
}
