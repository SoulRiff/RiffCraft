package dev.riffcraft.guide;

import dev.riffcraft.platform.Platform;
import dev.riffcraft.platform.Reg;

/** 新手指南用到的进度触发器注册。 */
public final class GuideTriggers {
    public static final Reg<MilestoneTrigger> MILESTONE =
            Platform.get().registry().trigger("milestone", MilestoneTrigger::new);

    /** 触发静态注册（须在各加载器触发注册之前调用）。 */
    public static void init() {}

    private GuideTriggers() {}
}
