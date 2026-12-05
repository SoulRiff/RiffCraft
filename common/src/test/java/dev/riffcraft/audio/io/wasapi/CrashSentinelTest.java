package dev.riffcraft.audio.io.wasapi;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class CrashSentinelTest {
    static final long S = 1_000_000_000L;

    @TempDir Path dir;

    @Test void lifecycleHealthyAfterFiveSeconds() {
        Path lock = dir.resolve("config/riffcraft-wasapi.lock");
        long[] now = {100 * S};
        CrashSentinel s = new CrashSentinel(lock, () -> now[0]);
        assertFalse(s.consumeLeftOver());
        s.beforeInit();
        assertTrue(Files.exists(lock));
        assertFalse(s.markHealthy(now[0] + 4 * S));
        assertTrue(Files.exists(lock));
        assertFalse(s.markHealthy(now[0] + 4_999_999_999L));
        assertTrue(s.markHealthy(now[0] + 5 * S));
        assertFalse(Files.exists(lock));
        assertTrue(s.markHealthy(now[0] + 6 * S)); // 幂等
    }

    /** 同一个哨兵给下一条流重新武装：要重新计时、重新删锁（上一条流健康过不算数）。 */
    @Test void reArmAfterHealthyStartsOver() {
        Path lock = dir.resolve("riffcraft-wasapi.lock");
        long[] now = {0};
        CrashSentinel s = new CrashSentinel(lock, () -> now[0]);
        s.beforeInit();
        assertTrue(s.markHealthy(5 * S));
        now[0] = 100 * S;
        s.beforeInit();
        assertTrue(Files.exists(lock));
        assertFalse(s.markHealthy(101 * S));
        assertTrue(Files.exists(lock));
        assertTrue(s.markHealthy(105 * S));
        assertFalse(Files.exists(lock));
    }

    @Test void leftoverDetectedByNextRun() {
        Path lock = dir.resolve("riffcraft-wasapi.lock");
        new CrashSentinel(lock, System::nanoTime).beforeInit(); // 模拟崩溃：未 markHealthy
        CrashSentinel next = new CrashSentinel(lock, System::nanoTime);
        assertTrue(next.consumeLeftOver());
        assertFalse(Files.exists(lock));
        assertFalse(next.consumeLeftOver()); // 只返回一次
    }

    @Test void markHealthyBeforeInitIsNoop() {
        CrashSentinel s = new CrashSentinel(dir.resolve("l.lock"), () -> 0L);
        assertFalse(s.markHealthy(99 * S));
    }

    @Test void ioFailuresAreSwallowedToSafeDefaults() throws IOException {
        // 父路径是个文件 -> 创建目录/写入都失败
        Path file = dir.resolve("blocker");
        Files.writeString(file, "x");
        CrashSentinel s = new CrashSentinel(file.resolve("sub/riffcraft-wasapi.lock"), () -> 0L);
        assertDoesNotThrow(s::beforeInit);
        assertFalse(s.consumeLeftOver());
        assertDoesNotThrow(() -> s.markHealthy(10 * S));
        assertDoesNotThrow(s::disarm);
    }

    @Test void failedWriteReportsNotArmed() throws IOException {
        Path file = dir.resolve("blocker");
        Files.writeString(file, "x");
        CrashSentinel s = new CrashSentinel(file.resolve("a.lock"), () -> 0L);
        assertFalse(s.beforeInit());
    }

    @Test void nullPathIsInert() {
        CrashSentinel s = new CrashSentinel(null, () -> 0L);
        assertFalse(s.beforeInit());
        assertFalse(s.consumeLeftOver());
    }

    @Test void disarmPreventsLeftover() {
        Path lock = dir.resolve("d.lock");
        CrashSentinel a = new CrashSentinel(lock, () -> 0L);
        a.beforeInit();
        a.disarm();
        assertFalse(Files.exists(lock));
        assertFalse(a.markHealthy(99 * S));
        assertFalse(new CrashSentinel(lock, () -> 0L).consumeLeftOver());
    }

    @Test void markHealthyDoesNoIoAfterHealthy() throws IOException {
        Path lock = dir.resolve("h.lock");
        CrashSentinel s = new CrashSentinel(lock, () -> 0L);
        s.beforeInit();
        assertTrue(s.markHealthy(6 * S));
        Files.writeString(lock, "other");
        assertTrue(s.markHealthy(7 * S));
        assertTrue(Files.exists(lock));
    }

    @Test void consumeLeftOverTrueEvenIfDeleteFails() throws IOException {
        Path lock = dir.resolve("dirlock");
        Files.createDirectories(lock.resolve("child")); // 非空目录：删除失败
        assertTrue(new CrashSentinel(lock, () -> 0L).consumeLeftOver());
    }
}
