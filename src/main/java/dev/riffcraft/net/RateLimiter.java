package dev.riffcraft.net;

/** 固定窗口限速：每个窗口最多放行 max 次。纯逻辑（服务器按玩家各存一个）。 */
public final class RateLimiter {
    private final int max;
    private final long windowMs;
    private long windowStart = Long.MIN_VALUE;
    private int count;

    public RateLimiter(int max, long windowMs) {
        this.max = max;
        this.windowMs = windowMs;
    }

    public synchronized boolean allow(long nowMs) {
        if (windowStart == Long.MIN_VALUE || nowMs - windowStart >= windowMs) {
            windowStart = nowMs;
            count = 0;
        }
        return ++count <= max;
    }
}
