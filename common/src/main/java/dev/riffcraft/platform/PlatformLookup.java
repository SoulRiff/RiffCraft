package dev.riffcraft.platform;

/** {@link Platform#get()} 的实现选择（单独成类，便于不触发服务加载就能测试）。 */
final class PlatformLookup {
    private PlatformLookup() {}

    /** 恰好一个实现才算数：没有或多于一个都直接失败（宁可启动报错，也不悄悄选一个）。 */
    static Platform select(Iterable<? extends Platform> found) {
        Platform chosen = null;
        for (Platform p : found) {
            if (chosen != null) {
                throw new IllegalStateException("Multiple dev.riffcraft.platform.Platform implementations found: "
                        + chosen.getClass().getName() + ", " + p.getClass().getName());
            }
            chosen = p;
        }
        if (chosen == null) throw new IllegalStateException("No dev.riffcraft.platform.Platform implementation found");
        return chosen;
    }
}
