package dev.riffcraft.platform.neoforge;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.net.ModNetwork;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

/** NeoForge 入口：通用初始化 + 把注册挂到模组总线。 */
@Mod(RiffCraft.MODID)
public final class RiffCraftNeoForge {
    public RiffCraftNeoForge(IEventBus modBus, ModContainer container) {
        RiffCraft.init();
        NeoForgePlatform.get().bind(modBus);
        modBus.addListener(ModNetwork::register);
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
    }
}
