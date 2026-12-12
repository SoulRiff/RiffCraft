package dev.riffcraft.fabric;

import dev.riffcraft.platform.Network;
import dev.riffcraft.platform.Platform;
import dev.riffcraft.platform.RegistryHelper;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.fabric.api.screenhandler.v1.ExtendedScreenHandlerFactory;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.CreativeModeTab;

import java.nio.file.Path;

/** Fabric 实现（由 ServiceLoader 创建）。 */
public final class FabricPlatform implements Platform {
    private final FabricRegistryHelper registry = new FabricRegistryHelper();
    private final FabricNetwork network = new FabricNetwork();

    @Override public RegistryHelper registry() { return registry; }

    @Override public Network network() { return network; }

    FabricNetwork fabricNetwork() { return network; }

    @Override public boolean isClient() { return FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT; }

    @Override public Path configDir() { return FabricLoader.getInstance().getConfigDir(); }

    @Override public boolean isModLoaded(String id) { return FabricLoader.getInstance().isModLoaded(id); }

    @Override
    public void openMenuWithPos(ServerPlayer player, MenuProvider provider, BlockPos pos, int slotsHint) {
        var data = new FabricRegistryHelper.MenuPos(pos, slotsHint);
        player.openMenu(new ExtendedScreenHandlerFactory<FabricRegistryHelper.MenuPos>() {
            @Override public FabricRegistryHelper.MenuPos getScreenOpeningData(ServerPlayer p) { return data; }

            @Override public Component getDisplayName() { return provider.getDisplayName(); }

            @Override public AbstractContainerMenu createMenu(int id, Inventory inv, Player p) { return provider.createMenu(id, inv, p); }

            @Override public boolean shouldCloseCurrentScreen() { return provider.shouldCloseCurrentScreen(); }
        });
    }

    @Override public CreativeModeTab.Builder creativeTabBuilder() { return FabricItemGroup.builder(); }

    /** Fabric 没有按键冲突上下文（踩钉默认键改为 G）。 */
    @Override public boolean keyConflictContextSupported() { return false; }

    @Override public java.util.List<String> launchArguments() {
        return java.util.List.of(FabricLoader.getInstance().getLaunchArguments(true));   // true = 去掉访问令牌等敏感参数
    }

    static FabricPlatform get() { return (FabricPlatform) Platform.get(); }
}
