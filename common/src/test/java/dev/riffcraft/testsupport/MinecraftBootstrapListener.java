package dev.riffcraft.testsupport;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * 所有单元测试开始前先引导原版注册表（ItemStack、BuiltInRegistries 等的静态初始化需要它）。
 * 以前 NeoForge 的 unitTest 启动器会替我们做；拆成 common 模块后用普通 JUnit 跑，就在这里做。
 */
public final class MinecraftBootstrapListener implements LauncherSessionListener {
    @Override
    public void launcherSessionOpened(LauncherSession session) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }
}
