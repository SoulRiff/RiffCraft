package dev.riffcraft.api;

import dev.riffcraft.RiffCraft;

import java.util.function.Supplier;

/** 初始化顺序：先让所有附属入口跑完，再做 RiffCraft 自己的注册。入口来源可注入（Fabric 传 FabricLoader 的入口列表）。 */
public final class AddonBootstrap {
    private AddonBootstrap() {}

    public static void run(Supplier<? extends Iterable<? extends RiffCraftAddon>> addons, Runnable registration) {
        try {
            for (RiffCraftAddon a : addons.get()) {
                try {
                    a.onRiffCraftInit();
                } catch (Throwable t) {
                    RiffCraft.LOG.error("RiffCraft addon entrypoint {} failed", a.getClass().getName(), t);
                }
            }
        } catch (Throwable t) {
            RiffCraft.LOG.error("Could not collect RiffCraft addon entrypoints", t);
        }
        registration.run();
    }
}
