package dev.riffcraft;

import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 加载器无关的公共部分；各加载器的入口类调用 {@link #init()}。 */
public final class RiffCraft {
    public static final String MODID = "riffcraft";
    public static final Logger LOG = LoggerFactory.getLogger("RiffCraft");

    /** 登记所有方块/物品/组件等（须在各加载器触发注册之前调用）。 */
    public static void init() {
        ModRegistry.register();
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MODID, path);
    }

    private RiffCraft() {}
}
