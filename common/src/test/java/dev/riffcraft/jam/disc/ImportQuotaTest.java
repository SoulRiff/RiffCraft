package dev.riffcraft.jam.disc;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 导入的冷却（只在内存里，失败的尝试也算）和每日次数（只算成功的，存盘，重启不清零）。 */
class ImportQuotaTest {
    static final UUID P = new UUID(0, 1), Q = new UUID(0, 2);
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final DiscConfig CFG = new DiscConfig(true, 60, 3);

    @TempDir Path dir;
    Path file;
    Instant now;

    @BeforeEach
    void setUp() {
        file = dir.resolve("data/riffcraft/import-quota.json");
        now = Instant.parse("2026-12-16T02:00:00Z");   // 上海 10:00
    }

    ImportQuota quota() { return new ImportQuota(file, () -> now, ZONE); }

    @Test
    void freshPlayerPasses() {
        ImportQuota q = quota();
        assertNull(q.check(P, 0, CFG));
        assertEquals(3, q.leftToday(P, CFG));
        assertEquals(0, q.cooldownLeftMs(P, 0, CFG));
    }

    @Test
    void cooldownStartsAtBeginAndFailedAttemptsCount() {
        ImportQuota q = quota();
        q.started(P, 1_000);          // 没有 succeeded：失败的尝试也计冷却
        assertEquals(ImportQuota.COOLDOWN, q.check(P, 1_000 + 59_999, CFG));
        assertEquals(1, q.cooldownLeftMs(P, 1_000 + 59_999, CFG));
        assertNull(q.check(P, 1_000 + 60_000, CFG));
        assertNull(q.check(Q, 1_000, CFG), "别的玩家不受影响");
        assertEquals(3, q.leftToday(P, CFG), "失败的尝试不占每日次数");
    }

    /** 冷却记录过了配置允许的最长冷却就没用了：下次有人开始导入时清掉，长期开着的服务器不会越攒越多。 */
    @Test
    void oldCooldownEntriesArePruned() {
        ImportQuota q = quota();
        q.started(P, 0);
        q.started(Q, 1_000);
        assertEquals(2, q.cooldownEntries());
        q.started(Q, 86_400_000L);
        assertEquals(1, q.cooldownEntries(), "只剩 Q");
        assertEquals(60_000, q.cooldownLeftMs(Q, 86_400_000L, CFG));
    }

    @Test
    void zeroCooldownNeverBlocks() {
        ImportQuota q = quota();
        q.started(P, 5);
        assertNull(q.check(P, 5, new DiscConfig(true, 0, 3)));
    }

    @Test
    void dailyCapCountsOnlySuccessAndResetsNextDay() {
        ImportQuota q = quota();
        DiscConfig c = new DiscConfig(true, 0, 2);
        q.succeeded(P);
        assertEquals(1, q.leftToday(P, c));
        q.succeeded(P);
        assertEquals(0, q.leftToday(P, c));
        assertEquals(ImportQuota.DAILY_CAP, q.check(P, 0, c));
        now = Instant.parse("2026-12-16T15:59:00Z");   // 上海 23:59，还是同一天
        assertEquals(ImportQuota.DAILY_CAP, q.check(P, 0, c));
        now = Instant.parse("2026-12-16T16:00:00Z");   // 上海 00:00，新的一天（服务器本地日期）
        assertNull(q.check(P, 0, c));
        assertEquals(2, q.leftToday(P, c));
    }

    @Test
    void survivesRestart() throws IOException {
        ImportQuota q = quota();
        q.started(P, 0);
        q.succeeded(P);
        q.succeeded(P);
        assertTrue(Files.isRegularFile(file));
        ImportQuota again = quota();       // 重启：从文件读回
        assertEquals(1, again.leftToday(P, CFG));
        assertNull(again.check(P, 0, CFG), "冷却只在内存里，重启后清零");
        again.succeeded(P);
        assertEquals(ImportQuota.DAILY_CAP, again.check(P, 0, CFG));
        assertEquals(3, quota().leftToday(Q, CFG));
    }

    @Test
    void restartOnAnotherDayStartsFresh() {
        quota().succeeded(P);
        now = now.plusSeconds(86400 * 2);
        assertEquals(3, quota().leftToday(P, CFG));
    }

    @Test
    void corruptFileIsTreatedAsEmptyAndRewritten() throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{not json");
        ImportQuota q = quota();
        assertEquals(3, q.leftToday(P, CFG));
        q.succeeded(P);
        assertEquals(2, quota().leftToday(P, CFG));
    }

    @Test
    void unwritableFileDoesNotThrow() throws IOException {
        Files.createDirectories(file.getParent().getParent());
        Files.writeString(file.getParent(), "a regular file where the directory should be");
        ImportQuota q = quota();
        assertDoesNotThrow(() -> q.succeeded(P));
        assertEquals(2, q.leftToday(P, CFG), "写盘失败也要在内存里记账");
    }

    @Test
    void noStrayTempFiles() throws IOException {
        ImportQuota q = quota();
        q.succeeded(P);
        try (var s = Files.list(file.getParent())) {
            assertEquals(1, s.count());
        }
    }
}
