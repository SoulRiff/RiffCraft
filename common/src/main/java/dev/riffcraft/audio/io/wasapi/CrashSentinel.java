package dev.riffcraft.audio.io.wasapi;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.LongSupplier;

/**
 * 崩溃哨兵：WASAPI 初始化前写锁文件（默认 config/riffcraft-wasapi.lock），成功稳定运行 5 秒后删除。
 * 下次启动发现残留 ⇒ 上次在 WASAPI 中崩溃 ⇒ 本次禁用 WASAPI 并提示一次（{@link #clearLeftOver} 让下次重新尝试）。
 * 所有 I/O 失败都吞掉并返回安全默认值，不记日志，由调用方决定。
 */
public final class CrashSentinel {
    public static final long HEALTHY_AFTER_NANOS = 5_000_000_000L;

    private final Path lock;
    private final LongSupplier clockNanos;
    private long initNanos;
    private boolean armed;

    public CrashSentinel(Path lock, LongSupplier clockNanos) {
        this.lock = lock;
        this.clockNanos = clockNanos;
    }

    /** 上次运行是否留下了锁文件。 */
    public boolean wasLeftOver() {
        try {
            return lock != null && Files.exists(lock);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 初始化前调用：写锁并开始计时。返回 false 表示没能写成功（无哨兵保护）。 */
    public boolean beforeInit() {
        if (lock == null) return false;
        try {
            Path parent = lock.getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.write(lock, "wasapi-init\n".getBytes(StandardCharsets.UTF_8));
            initNanos = clockNanos.getAsLong();
            armed = true;
            return true;
        } catch (IOException | RuntimeException e) {
            armed = false;
            return false;
        }
    }

    /** 距初始化满 5 秒则删除锁并返回 true（之后重复调用也返回 true）；未武装或未满返回 false。 */
    public boolean markHealthy(long nowNanos) {
        if (!armed) return false;
        if (nowNanos - initNanos < HEALTHY_AFTER_NANOS) return false;
        try {
            Files.deleteIfExists(lock);
        } catch (IOException | RuntimeException e) {
            return false;
        }
        return true;
    }

    /** 提示过玩家后清除残留锁，使下次启动重新尝试 WASAPI。 */
    public void clearLeftOver() {
        if (lock == null) return;
        try {
            Files.deleteIfExists(lock);
        } catch (IOException | RuntimeException ignored) {
            // 安全默认：保留锁，下次仍禁用
        }
    }
}
