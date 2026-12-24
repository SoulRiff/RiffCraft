package dev.riffcraft.client.play;

/** 其他玩家演奏状态的全局入口（客户端主线程）。时间用客户端 tick 计数。 */
public final class RemoteStates {
    private static final RemotePlayStates STORE = new RemotePlayStates();
    private static long now;

    private RemoteStates() {}

    /** 每个客户端 tick 调一次。 */
    public static void tick() {
        now++;
        STORE.expire(now);
    }

    public static void update(int entityId, boolean playing, int level) { STORE.put(entityId, playing, level, now); }

    public static boolean playing(int entityId) { return STORE.playing(entityId, now); }

    public static float level(int entityId) { return STORE.level(entityId, now); }

    public static void remove(int entityId) { STORE.remove(entityId); }

    public static void clear() { STORE.clear(); }
}
