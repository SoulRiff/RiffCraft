package dev.riffcraft.platform.neoforge;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.platform.CommonHooks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** NeoForge 游戏总线事件 → {@link CommonHooks}。 */
@EventBusSubscriber(modid = RiffCraft.MODID)
public final class NeoForgeCommonEvents {
    private NeoForgeCommonEvents() {}

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Post e) {
        CommonHooks.onPlayerTick(e.getEntity());
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent e) {
        CommonHooks.onPlayerLogin(e.getEntity());
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        CommonHooks.onPlayerLogout(e.getEntity());
    }

    /** 世界载入之前（与 Fabric 的 SERVER_STARTING 同时机）。 */
    @SubscribeEvent
    public static void serverStarting(ServerAboutToStartEvent e) {
        CommonHooks.onServerStarting(e.getServer());
    }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post e) {
        CommonHooks.onServerTick(e.getServer());
    }

    @SubscribeEvent
    public static void serverStopped(ServerStoppedEvent e) {
        CommonHooks.onServerStopped(e.getServer());
    }
}
