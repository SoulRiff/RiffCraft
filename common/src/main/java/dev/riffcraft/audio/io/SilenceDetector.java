package dev.riffcraft.audio.io;

/**
 * 输入一直是"数字静音"（每个采样都正好是 0）超过 3 秒，基本可以断定设备没把声音交给我们：
 * Windows/macOS 的麦克风隐私开关没允许、选错了设备、或声卡在独占模式下被别的程序占用。
 * 真实的声卡哪怕没插琴也有底噪，不会正好是 0。纯逻辑，时间由调用者给。
 */
public final class SilenceDetector {
    static final long LIMIT_NS = 3_000_000_000L;
    // 单写（音频/实时线程）单读（监视循环），volatile 足够
    private volatile long firstBlock = -1, lastSignal = -1;

    public void reset() { firstBlock = -1; lastSignal = -1; }

    /** 每处理一块调用一次：peak 是这一块的峰值（增益之前或之后都行，0 就是 0）。 */
    public void onBlock(float peak, long nowNs) {
        if (firstBlock < 0) firstBlock = nowNs;
        if (peak != 0f) lastSignal = nowNs;
    }

    public boolean silent(long nowNs) {
        if (firstBlock < 0) return false;
        long since = lastSignal < 0 ? firstBlock : lastSignal;
        return nowNs - since > LIMIT_NS;
    }
}
