package dev.riffcraft.guide;

import dev.riffcraft.net.RateLimiter;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 客户端上报 milestone 的闸门（纯逻辑）：id 白名单、每人每秒最多 2 次、必须手持吉他。 */
public final class MilestoneGate {
    /** 只有这些 id 允许由客户端上报；其余由服务端事件点自己判定。 */
    public static final Set<String> CLIENT_IDS = Set.of(Milestones.AMP_CONNECTED, Milestones.PEDAL_IN_CHAIN);

    private final Map<UUID, RateLimiter> limits = new ConcurrentHashMap<>();

    public boolean accept(UUID player, String id, boolean holdingGuitar, long nowMs) {
        if (id == null || !CLIENT_IDS.contains(id) || !holdingGuitar) return false;
        return limits.computeIfAbsent(player, k -> new RateLimiter(2, 1000)).allow(nowMs);
    }

    /** 玩家登出时清掉他的限速器。 */
    public void forget(UUID player) { limits.remove(player); }
}
