package dev.riffcraft.audio.io.wasapi;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.LongSupplier;

/**
 * 崩溃哨兵：WASAPI 初始化前写锁文件（默认 config/riffcraft-wasapi.lock），成功稳定运行 5 秒后删除。
 * 下次启动发现残留 ⇒ 上次在 WASAPI 中崩溃 ⇒ 本次禁用 WASAPI 并提示一次（{@link #consumeLeftOver} 已删锁，下次重试）。
 * 所有 I/O 失败都吞掉并返回安全默认值，不记日志，由调用方决定。
 */
public final class CrashSentinel {
    public static final long HEALTHY_AFTER_NANOS = 5_000_000_000L;

    private final Path lock;
    private final LongSupplier clockNanos;
    // volatile：引擎线程写，JVM 退出钩子线程也会 disarm
    private volatile long initNanos;
    private volatile boolean armed;
    private volatile boolean healthy;

    public CrashSentinel(Path lock, LongSupplier clockNanos) {
        this.lock = lock;
        this.clockNanos = clockNanos;
    }

    /**
     * 启动时调用一次：上次运行是否留下锁文件。返回 true 只发生一次，并立即删除锁
     * （删除失败也返回 true）。只在非音频线程调用。
     */
    public boolean consumeLeftOver() {
        if (lock == null) return false;
        try {
            if (!Files.exists(lock)) return false;
        } catch (RuntimeException e) {
            return false;
        }
        try {
            Files.deleteIfExists(lock);
        } catch (IOException | RuntimeException ignored) {
            // 删不掉也照样报告“上次崩溃”
        }
        return true;
    }

    /** 初始化前调用：写锁并开始计时。返回 false 表示没能写成功（无哨兵保护）。 */
    public boolean beforeInit() {
        if (lock == null) return false;
        try {
            Path parent = lock.getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.write(lock, "wasapi-init\n".getBytes(StandardCharsets.UTF_8));
            initNanos = clockNanos.getAsLong();
            healthy = false;   // 每次（重新）初始化都重新计时：上一条流"健康"过不代表这一次也是
            armed = true;
            return true;
        } catch (IOException | RuntimeException e) {
            armed = false;
            return false;
        }
    }

    /**
     * 距初始化满 5 秒则删除锁并返回 true；此后不再做任何 I/O。未武装或未满返回 false。
     * 含文件 I/O：绝不能在音频线程调用。
     */
    public boolean markHealthy(long nowNanos) {
        if (healthy) return true;
        if (!armed) return false;
        if (nowNanos - initNanos < HEALTHY_AFTER_NANOS) return false;
        try {
            Files.deleteIfExists(lock);
        } catch (IOException | RuntimeException e) {
            return false;
        }
        armed = false;
        healthy = true;
        return true;
    }

    /** 后端关闭 / 退出时调用：删除锁并解除武装，5 秒内退出不会被当成崩溃。非音频线程。 */
    public void disarm() {
        armed = false;
        if (lock == null) return;
        try {
            Files.deleteIfExists(lock);
        } catch (IOException | RuntimeException ignored) {
            // 安全默认：保留锁
        }
    }
}
