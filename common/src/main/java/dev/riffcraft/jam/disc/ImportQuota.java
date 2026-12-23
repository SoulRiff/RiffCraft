package dev.riffcraft.jam.disc;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.riffcraft.RiffCraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 导入的冷却和每日次数（服务器，主线程用）。
 * <ul>
 * <li><b>冷却</b>：{@link #started} 在服务器接受导入请求时调用，失败的尝试也计；只在内存里，重启后清零。</li>
 * <li><b>每日次数</b>：只算 {@link #succeeded} 的成功导入，按服务器本地日期（{@code zone}）；每成功一次原子写一次 JSON
 * （{@code <世界>/data/riffcraft/import-quota.json}），重启后不清零。文件读不出来就当空的，写不了只记日志、内存里照常记账。</li>
 * </ul>
 * 上限（冷却秒数、每日次数）每次由调用方传 {@link DiscConfig} 进来，所以改设置不用重启。
 */
public final class ImportQuota {
    /** {@link #check} 的拒绝原因（语言键）。 */
    public static final String COOLDOWN = "riffcraft.disc.import.cooldown";
    public static final String DAILY_CAP = "riffcraft.disc.import.daily_cap";

    /** 配置里 importCooldownSeconds 的最大值（86400 秒）：比这更早的冷却记录对任何设置都没用了。 */
    private static final long MAX_COOLDOWN_MS = 86_400_000L;

    private record Day(LocalDate date, int count) {}

    private final Path file;
    private final Supplier<Instant> clock;
    private final ZoneId zone;
    private final Map<UUID, Day> days = new HashMap<>();
    private final Map<UUID, Long> startedAt = new HashMap<>();

    public ImportQuota(Path file, Supplier<Instant> clock, ZoneId zone) {
        this.file = file;
        this.clock = clock;
        this.zone = zone;
        load();
    }

    private LocalDate today() { return LocalDate.ofInstant(clock.get(), zone); }

    /** null = 可以开始；否则是 {@link #COOLDOWN} 或 {@link #DAILY_CAP}。nowMs 是服务器单调毫秒（和 {@link #started} 同一个钟）。 */
    public String check(UUID player, long nowMs, DiscConfig cfg) {
        if (cooldownLeftMs(player, nowMs, cfg) > 0) return COOLDOWN;
        if (leftToday(player, cfg) <= 0) return DAILY_CAP;
        return null;
    }

    /** 服务器接受了这个玩家的导入请求：冷却从现在开始。 */
    public void started(UUID player, long nowMs) {
        startedAt.values().removeIf(t -> nowMs - t >= MAX_COOLDOWN_MS);   // 肯定过了冷却的旧记录
        startedAt.put(player, nowMs);
    }

    int cooldownEntries() { return startedAt.size(); }

    /** 一次导入成功：今天的次数 +1 并存盘。 */
    public void succeeded(UUID player) {
        LocalDate t = today();
        Day d = days.get(player);
        days.put(player, new Day(t, (d != null && d.date.equals(t) ? d.count : 0) + 1));
        save(t);
    }

    /** 今天还能成功导入几次（不会小于 0）。 */
    public int leftToday(UUID player, DiscConfig cfg) {
        Day d = days.get(player);
        int used = d != null && d.date.equals(today()) ? d.count : 0;
        return Math.max(0, cfg.perDay() - used);
    }

    /** 冷却还剩多少毫秒（0 = 没在冷却）。 */
    public long cooldownLeftMs(UUID player, long nowMs, DiscConfig cfg) {
        Long s = startedAt.get(player);
        if (s == null) return 0;
        return Math.max(0, s + cfg.cooldownSeconds() * 1000L - nowMs);
    }

    // ───────────── 存盘 ─────────────

    private void load() {
        if (!Files.isRegularFile(file)) return;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, com.google.gson.JsonElement> e : o.entrySet()) {
                try {
                    JsonObject v = e.getValue().getAsJsonObject();
                    days.put(UUID.fromString(e.getKey()), new Day(LocalDate.parse(v.get("day").getAsString()),
                            Math.max(0, v.get("count").getAsInt())));
                } catch (RuntimeException bad) {   // 这一条坏了：跳过，其余照读
                    RiffCraft.LOG.warn("Ignoring bad import quota entry {}: {}", e.getKey(), bad.toString());
                }
            }
        } catch (IOException | JsonParseException | IllegalStateException | DateTimeParseException e) {
            RiffCraft.LOG.warn("Cannot read import quota {}; starting empty: {}", file, e.toString());
            days.clear();
        }
    }

    /** 原子写：先写同目录的 .tmp 再改名。只存今天的（旧日期的没用了，顺手清掉）。 */
    private void save(LocalDate today) {
        days.values().removeIf(d -> !d.date.equals(today));
        JsonObject o = new JsonObject();
        for (Map.Entry<UUID, Day> e : days.entrySet()) {
            JsonObject v = new JsonObject();
            v.addProperty("day", e.getValue().date.toString());
            v.addProperty("count", e.getValue().count);
            o.add(e.getKey().toString(), v);
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(tmp, o.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            RiffCraft.LOG.warn("Cannot save import quota {}: {}", file, e.toString());
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // 清不掉就留着，下次写会覆盖
            }
        }
    }
}
