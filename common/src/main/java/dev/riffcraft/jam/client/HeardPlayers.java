package dev.riffcraft.jam.client;

import dev.riffcraft.ClientConfig;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 客户端"最近听到谁在弹"的登记表（不碰任何 Minecraft 类）；静音名单存在 {@link ClientConfig#MUTED_PLAYERS}。 */
public final class HeardPlayers {
    /** 超过这么久没动静的条目会在下次登记时清掉。 */
    private static final long FORGET_NANOS = 60_000_000_000L;
    private static final Map<UUID, Heard> HEARD = new ConcurrentHashMap<>();

    public record Heard(UUID id, String name, long lastNanos) {}

    private HeardPlayers() {}

    public static void noteActive(UUID id, String name, long nowNanos) {
        HEARD.put(id, new Heard(id, name, nowNanos));
        HEARD.values().removeIf(h -> nowNanos - h.lastNanos() > FORGET_NANOS);
    }

    /** 窗口内有动静的玩家，最近的在前。 */
    public static List<Heard> activeWithin(long nowNanos, long windowNanos) {
        List<Heard> out = new ArrayList<>();
        for (Heard h : HEARD.values()) if (nowNanos - h.lastNanos() <= windowNanos) out.add(h);
        out.sort(Comparator.comparingLong(Heard::lastNanos).reversed());
        return out;
    }

    public static boolean isMuted(UUID id) {
        return ClientConfig.MUTED_PLAYERS.get().contains(id.toString());
    }

    public static void setMuted(UUID id, boolean muted) {
        List<String> cur = new ArrayList<>(ClientConfig.MUTED_PLAYERS.get());
        cur.remove(id.toString());
        if (muted) cur.add(id.toString());
        ClientConfig.MUTED_PLAYERS.set(cur);
    }

    public static void toggleMuted(UUID id) { setMuted(id, !isMuted(id)); }

    /** 测试用。 */
    static void clear() { HEARD.clear(); }
}
