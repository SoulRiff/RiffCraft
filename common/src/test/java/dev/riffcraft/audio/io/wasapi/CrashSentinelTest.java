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
        assertFalse(s.wasLeftOver());
        s.beforeInit();
        assertTrue(Files.exists(lock));
        assertFalse(s.markHealthy(now[0] + 4 * S));
        assertTrue(Files.exists(lock));
        assertFalse(s.markHealthy(now[0] + 4_999_999_999L));
        assertTrue(s.markHealthy(now[0] + 5 * S));
        assertFalse(Files.exists(lock));
        assertTrue(s.markHealthy(now[0] + 6 * S)); // 幂等
    }

    @Test void leftoverDetectedByNextRun() {
        Path lock = dir.resolve("riffcraft-wasapi.lock");
        new CrashSentinel(lock, System::nanoTime).beforeInit(); // 模拟崩溃：未 markHealthy
        CrashSentinel next = new CrashSentinel(lock, System::nanoTime);
        assertTrue(next.wasLeftOver());
        next.clearLeftOver(); // UI 提示一次后清除
        assertFalse(next.wasLeftOver());
        assertFalse(Files.exists(lock));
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
        assertFalse(s.wasLeftOver());
        assertDoesNotThrow(() -> s.markHealthy(10 * S));
        assertDoesNotThrow(s::clearLeftOver);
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
        assertFalse(s.wasLeftOver());
    }
}
