package dev.riffcraft.client.play;

import java.util.HashMap;
import java.util.Map;

/** 其他玩家的演奏状态（按实体 id），40 tick 没更新就过期。纯逻辑，只在客户端主线程使用。 */
public final class RemotePlayStates {
    public static final int EXPIRE_TICKS = 40;

    private record State(boolean playing, int level, long tick) {}

    private final Map<Integer, State> states = new HashMap<>();

    public void put(int entityId, boolean playing, int level, long tick) {
        states.put(entityId, new State(playing, Math.max(0, Math.min(15, level)), tick));
    }

    public boolean playing(int entityId, long tick) {
        State s = states.get(entityId);
        return s != null && s.playing() && tick - s.tick() < EXPIRE_TICKS;
    }

    public float level(int entityId, long tick) {
        State s = states.get(entityId);
        return s != null && tick - s.tick() < EXPIRE_TICKS ? s.level() / 15f : 0f;
    }

    /** 注销一个实体（投影被拿掉时）。 */
    public void remove(int entityId) {
        states.remove(entityId);
    }

    public void expire(long tick) {
        states.values().removeIf(s -> tick - s.tick() >= EXPIRE_TICKS);
    }

    public void clear() {
        states.clear();
    }
}
