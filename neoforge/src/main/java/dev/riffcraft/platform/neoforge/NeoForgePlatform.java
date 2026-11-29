package dev.riffcraft.platform.neoforge;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.platform.Network;
import dev.riffcraft.platform.Platform;
import dev.riffcraft.platform.RegistryHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.item.CreativeModeTab;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.file.Path;

/** NeoForge 实现（由 ServiceLoader 创建）。 */
public final class NeoForgePlatform implements Platform {
    private final NeoForgeRegistryHelper registry = new NeoForgeRegistryHelper(RiffCraft.MODID);

    private final NeoForgeNetwork network = new NeoForgeNetwork();

    @Override public RegistryHelper registry() { return registry; }

    @Override public Network network() { return network; }

    @Override public boolean isClient() { return FMLEnvironment.dist.isClient(); }

    @Override public Path configDir() { return FMLPaths.CONFIGDIR.get(); }

    @Override public boolean isModLoaded(String id) { return ModList.get().isLoaded(id); }

    @Override
    public void openMenuWithPos(ServerPlayer player, MenuProvider provider, BlockPos pos, int slotsHint) {
        player.openMenu(provider, buf -> {
            buf.writeBlockPos(pos);
            buf.writeVarInt(slotsHint);
        });
    }

    @Override public CreativeModeTab.Builder creativeTabBuilder() { return CreativeModeTab.builder(); }

    @Override public boolean keyConflictContextSupported() { return true; }

    /** 把已登记的所有 DeferredRegister 挂到模组总线。 */
    void bind(IEventBus modBus) { registry.bind(modBus); }

    NeoForgeNetwork neoNetwork() { return network; }

    static NeoForgePlatform get() { return (NeoForgePlatform) Platform.get(); }
}
