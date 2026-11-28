package dev.riffcraft.platform.neoforge;

import dev.riffcraft.RiffCraft;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** NeoForge 入口：通用初始化 + 把注册挂到模组总线。 */
@Mod(RiffCraft.MODID)
public final class RiffCraftNeoForge {
    public RiffCraftNeoForge(IEventBus modBus, ModContainer container) {
        RiffCraft.init();
        NeoForgePlatform.get().bind(modBus);
        modBus.addListener(RegisterPayloadHandlersEvent.class, NeoForgePlatform.get().neoNetwork()::onRegister);
    }
}
