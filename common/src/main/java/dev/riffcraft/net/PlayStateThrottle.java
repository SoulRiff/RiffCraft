package dev.riffcraft.net;

/**
 * 演奏状态上报节流：状态（开始/停止）变化立刻发；电平（0～15）变化至少间隔 4 tick；
 * 演奏中至少每 20 tick 重发一次，防止别人那边的状态过期。纯逻辑。
 */
public final class PlayStateThrottle {
    public static final int MIN_INTERVAL = 4, KEEPALIVE = 20;

    private boolean sent;
    private boolean lastPlaying;
    private int lastLevel = -1;
    private long lastTick;

    public boolean shouldSend(boolean playing, int level, long tick) {
        boolean send;
        if (!sent || playing != lastPlaying) send = true;
        else if (!playing) send = false;
        else if (tick - lastTick >= KEEPALIVE) send = true;
        else send = level != lastLevel && tick - lastTick >= MIN_INTERVAL;
        if (send) {
            sent = true;
            lastPlaying = playing;
            lastLevel = level;
            lastTick = tick;
        }
        return send;
    }
}
