package dev.riffcraft.client.play;

/**
 * 防止误触：按住右键时原版每 4 tick 重复触发"使用"，10 tick 内的重复开关请求忽略；
 * 潜行只有"重新按下"才停止演奏（开始时已经在潜行，或使用"潜行：切换"模式时不会立刻停下）。纯逻辑。
 */
public final class ToggleGuard {
    public static final int MIN_TICKS = 10;

    private long lastAccepted = Long.MIN_VALUE / 2;
    private boolean prevSneak = true;

    public boolean accept(long tick) {
        if (tick - lastAccepted <= MIN_TICKS) return false;
        lastAccepted = tick;
        return true;
    }

    /** 开始一次演奏时调用：把当前已按住的潜行当作"旧的按下"。 */
    public void startSession() {
        prevSneak = true;
    }

    /** 每 tick 传入潜行状态；只有从松开变为按下的那一刻返回 true。 */
    public boolean sneakPressed(boolean sneaking) {
        boolean fresh = sneaking && !prevSneak;
        prevSneak = sneaking;
        return fresh;
    }
}
