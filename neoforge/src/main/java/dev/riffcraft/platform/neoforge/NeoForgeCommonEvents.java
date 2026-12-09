package dev.riffcraft.platform.neoforge;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.platform.CommonHooks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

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
}
