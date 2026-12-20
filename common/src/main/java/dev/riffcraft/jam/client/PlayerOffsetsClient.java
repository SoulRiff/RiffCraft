package dev.riffcraft.jam.client;

import dev.riffcraft.jam.disc.PlayerOverrides;
import dev.riffcraft.jam.net.SongPayloads;
import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 客户端缓存的唱机站位覆盖（按唱机主格坐标）：服务器随 SongState 一起推来，整表替换。登录 / 登出和唱机被拆（SongRemoved）时清掉。
 * 只在客户端主线程读写。
 */
public final class PlayerOffsetsClient {
    private PlayerOffsetsClient() {}

    private static final Map<BlockPos, Map<UUID, PlayerOverrides.Offset>> CACHE = new HashMap<>();

    public static void put(SongPayloads.PlayerOffsets m) {
        if (m.offsets().isEmpty()) CACHE.remove(m.pos()); else CACHE.put(m.pos().immutable(), m.offsets());
    }

    public static Map<UUID, PlayerOverrides.Offset> get(BlockPos pos) { return CACHE.getOrDefault(pos, Map.of()); }

    public static void remove(BlockPos pos) { CACHE.remove(pos); }

    public static void clear() { CACHE.clear(); }
}
