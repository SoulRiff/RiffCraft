package dev.riffcraft.audio.io;

import java.util.Locale;

/**
 * 输入电平日志节流（纯逻辑，调用者给时间）：启动后前 3 秒每秒一行，之后每分钟一行。
 * 每行是这一段时间内的最大峰值（已乘输入增益）。让用户的 latest.log 能看出信号有没有进来。
 */
public final class InputPeakLog {
    private static final long SEC = 1_000_000_000L;
    private final long start;
    private long next;
    private float max;

    public InputPeakLog(long startNs) {
        start = startNs;
        next = startNs + SEC;
    }

    /** 喂一块的峰值；到点返回要记的那一行，否则 null。 */
    public String onBlock(float peak, long nowNs) {
        if (peak > max) max = peak;
        if (nowNs < next) return null;
        long elapsed = (nowNs - start) / SEC;
        String line = String.format(Locale.ROOT, "Input peak t=%ds: %.4f", elapsed, max);
        max = 0;
        next = elapsed < 3 ? next + SEC : start + ((elapsed / 60) + 1) * 60 * SEC;
        return line;
    }
}
