package dev.riffcraft.net;

import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 服务器上每个玩家最近一次上报的演奏状态（磨损逻辑在 {@code CommonHooks.onPlayerTick}）。 */
public final class StringWear {
    private StringWear() {}

    /** 玩家最近一次上报的演奏状态：{playing ? 1 : 0, 电平 0–15}。 */
    private static final Map<UUID, int[]> STATE = new ConcurrentHashMap<>();

    public static void update(Player p, boolean playing, int level) {
        STATE.put(p.getUUID(), new int[]{playing ? 1 : 0, level});
    }

    public static int[] state(UUID id) { return STATE.get(id); }

    public static void forget(UUID id) { STATE.remove(id); }
}
