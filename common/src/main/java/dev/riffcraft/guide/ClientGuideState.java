package dev.riffcraft.guide;

import java.util.HashSet;
import java.util.Set;

/** 新手指南的客户端状态（纯逻辑）：拿吉他提示每次启动一次，里程碑上报每个世界每个 id 一次。 */
public final class ClientGuideState {
    private boolean hinted;
    private final Set<String> reported = new HashSet<>();

    /** 副手拿着吉他且向导没做完时，本次启动第一次返回 true。 */
    public boolean shouldHint(boolean offhandGuitar, boolean wizardDone) {
        if (!offhandGuitar || wizardDone || hinted) return false;
        hinted = true;
        return true;
    }

    /** 这个 id 本世界第一次返回 true。 */
    public boolean shouldReport(String id) {
        return reported.add(id);
    }

    /** 退出世界：已上报的清空（提示是每次启动一次，不清）。 */
    public void resetWorld() {
        reported.clear();
    }
}
