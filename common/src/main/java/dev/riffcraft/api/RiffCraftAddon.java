package dev.riffcraft.api;

/**
 * 附属模组的初始化入口（与加载器无关）。
 * Fabric：在 fabric.mod.json 的 {@code "entrypoints"} 里用键 {@code "riffcraft"} 声明实现类，
 * RiffCraft 会在自己注册任何东西之前调用 {@link #onRiffCraftInit()}，所以这里调用 {@link RiffCraftApi#addAmpBlock} 一定生效。
 * NeoForge：模组构造阶段直接调用 {@code RiffCraftApi.*} 即可（不需要这个接口）。
 */
public interface RiffCraftAddon {
    void onRiffCraftInit();
}
