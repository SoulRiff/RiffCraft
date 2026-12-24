package dev.riffcraft.platform;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.item.CreativeModeTab;

import java.nio.file.Path;
import java.util.ServiceLoader;

/** 加载器无关的平台入口；实现由 {@link ServiceLoader} 按 META-INF/services 找到。 */
public interface Platform {
    RegistryHelper registry();

    Network network();

    boolean isClient();

    Path configDir();

    boolean isModLoaded(String id);

    /** 打开一个用 {@link RegistryHelper#menuWithPos} 注册的界面：额外数据为（方块位置, 槽位提示）。 */
    void openMenuWithPos(ServerPlayer player, MenuProvider provider, BlockPos pos, int slotsHint);

    /** 本加载器推荐的创造模式物品栏 builder。 */
    CreativeModeTab.Builder creativeTabBuilder();

    /** 加载器是否支持按键冲突上下文（同键多绑定、按情境生效）。决定踩钉键的默认按键。 */
    boolean keyConflictContextSupported();

    /** 游戏的启动参数（去掉敏感项）；加载器拿不到就是空列表（调用方再退回别的办法）。录音者皮肤缓存找 --assetsDir 用。 */
    default java.util.List<String> launchArguments() { return java.util.List.of(); }

    static Platform get() {
        return Holder.INSTANCE;
    }

    final class Holder {
        private static final Platform INSTANCE = PlatformLookup.select(ServiceLoader.load(Platform.class, Platform.class.getClassLoader()));

        private Holder() {}
    }
}
