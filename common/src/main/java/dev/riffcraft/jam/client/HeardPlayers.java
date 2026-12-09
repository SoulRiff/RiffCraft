package dev.riffcraft.jam.client;

import dev.riffcraft.ClientConfig;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 客户端"最近听到谁在弹"的登记表（不碰任何 Minecraft 类）。静音名单存在 {@link ClientConfig#MUTED_PLAYERS}，
 * 条目是 "uuid" 或 "uuid|最后已知名字"（后者让没在弹的被静音玩家也能在列表里显示并取消静音）。
 */
public final class HeardPlayers {
    /** 超过这么久没动静的条目会在下次登记时清掉。 */
    private static final long FORGET_NANOS = 60_000_000_000L;
    private static final Map<UUID, Heard> HEARD = new ConcurrentHashMap<>();
    /** 首次听到的先后序号：行顺序按它排，不会因为谁刚好又出声而跳动。 */
    private static final Map<UUID, Long> FIRST_SEEN = new ConcurrentHashMap<>();
    private static final AtomicLong SEQ = new AtomicLong();

    public record Heard(UUID id, String name, long lastNanos) {}

    /** 列表里的一行：active = 窗口内正在弹；否则是被静音但没声音的玩家。 */
    public record Row(UUID id, String name, boolean active, boolean muted) {}

    private HeardPlayers() {}

    public static void noteActive(UUID id, String name, long nowNanos) {
        HEARD.put(id, new Heard(id, name, nowNanos));
        FIRST_SEEN.computeIfAbsent(id, k -> SEQ.incrementAndGet());
        HEARD.values().removeIf(h -> nowNanos - h.lastNanos() > FORGET_NANOS);
        FIRST_SEEN.keySet().removeIf(k -> !HEARD.containsKey(k));
        if (isMuted(id) && !name.equals(mutedName(id))) setMuted(id, name, true);   // 刷新存下的名字
    }

    /** 窗口内有动静的玩家，最近的在前。 */
    public static List<Heard> activeWithin(long nowNanos, long windowNanos) {
        List<Heard> out = new ArrayList<>();
        for (Heard h : HEARD.values()) if (nowNanos - h.lastNanos() <= windowNanos) out.add(h);
        out.sort(Comparator.comparingLong(Heard::lastNanos).reversed());
        return out;
    }

    /** K 菜单用的行：先是正在弹的（先听到的在前，再按名字，顺序稳定），再是被静音但没在弹的（按名字）。 */
    public static List<Row> rows(long nowNanos, long windowNanos) {
        List<Heard> act = activeWithin(nowNanos, windowNanos);
        act.sort(Comparator.<Heard>comparingLong(h -> FIRST_SEEN.getOrDefault(h.id(), Long.MAX_VALUE))
                .thenComparing(Heard::name).thenComparing(Heard::id));
        List<Row> out = new ArrayList<>();
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        for (Heard h : act) {
            out.add(new Row(h.id(), h.name(), true, isMuted(h.id())));
            seen.add(h.id());
        }
        List<Row> silent = new ArrayList<>();
        for (String e : ClientConfig.MUTED_PLAYERS.get()) {
            UUID id = uuidOf(e);
            if (id != null && seen.add(id)) {
                String n = nameOf(e);
                silent.add(new Row(id, n.isEmpty() ? id.toString().substring(0, 8) : n, false, true));
            }
        }
        silent.sort(Comparator.comparing(Row::name).thenComparing(Row::id));
        out.addAll(silent);
        return out;
    }

    public static boolean isMuted(UUID id) { return mutedSet().contains(id); }

    /** 缓存的静音名单：配置的列表对象没换（没 set、没重新加载）就直接返回同一个不可变 Set，不重新解析。任意线程可调。 */
    public static java.util.Set<UUID> mutedSet() {
        List<String> src = ClientConfig.MUTED_PLAYERS.get();
        MutedCache c = mutedCache;
        if (c.src() != src) {
            java.util.Set<UUID> s = new java.util.HashSet<>();
            for (String e : src) {
                UUID id = uuidOf(e);
                if (id != null) s.add(id);
            }
            c = new MutedCache(src, java.util.Set.copyOf(s));
            mutedCache = c;
        }
        return c.set();
    }

    private record MutedCache(List<String> src, java.util.Set<UUID> set) {}
    private static volatile MutedCache mutedCache = new MutedCache(null, java.util.Set.of());

    private static String mutedName(UUID id) {
        for (String e : ClientConfig.MUTED_PLAYERS.get()) if (id.equals(uuidOf(e))) return nameOf(e);
        return "";
    }

    public static void setMuted(UUID id, boolean muted) {
        Heard h = HEARD.get(id);
        setMuted(id, h == null ? mutedName(id) : h.name(), muted);
    }

    public static void setMuted(UUID id, String name, boolean muted) {
        List<String> cur = new ArrayList<>(ClientConfig.MUTED_PLAYERS.get());
        cur.removeIf(e -> id.equals(uuidOf(e)));
        if (muted) cur.add(name == null || name.isEmpty() ? id.toString() : id + "|" + name);
        ClientConfig.MUTED_PLAYERS.set(cur);
    }

    public static void toggleMuted(UUID id, String name) { setMuted(id, name, !isMuted(id)); }

    /** 配置项是否合法："uuid" 或 "uuid|名字"。 */
    public static boolean validEntry(String e) { return uuidOf(e) != null; }

    private static UUID uuidOf(String e) {
        int bar = e.indexOf('|');
        try {
            return UUID.fromString(bar < 0 ? e : e.substring(0, bar));
        } catch (IllegalArgumentException x) {
            return null;
        }
    }

    private static String nameOf(String e) {
        int bar = e.indexOf('|');
        return bar < 0 ? "" : e.substring(bar + 1);
    }

    /** 测试用。 */
    static void clear() { HEARD.clear(); FIRST_SEEN.clear(); }
}
