package dev.riffcraft.jam.clock;

import dev.riffcraft.net.ModNetwork;
import dev.riffcraft.platform.Platform;
import net.minecraft.client.Minecraft;

/** 客户端时钟同步的总装（仅客户端；由 {@code ClientHooks} 在登录/登出/每 tick 调用，pong 由 ModNetwork 转来）。 */
public final class ClockClient {
    private ClockClient() {}

    /** 当前服务器的时钟差估计（Task 8 用 serverNowMs，走带时钟也读它）。 */
    public static final ClockSync SYNC = new ClockSync();
    private static final ClockPingSchedule SCHEDULE = new ClockPingSchedule();

    public static void onLogin() { reset(); }

    public static void onLogout() { reset(); }

    private static void reset() {
        SYNC.reset();
        SCHEDULE.reset();
    }

    /** 主线程每 tick：服务器有时钟频道才按计划发 ping。 */
    public static void onTick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) return;
        if (!Platform.get().network().serverAccepts(ModNetwork.ClockPing.TYPE)) return;
        long now = System.nanoTime();
        if (SCHEDULE.due(now)) Platform.get().network().sendToServer(new ModNetwork.ClockPing(now));
    }

    /** 主线程：收到 pong。 */
    public static void onPong(ModNetwork.ClockPong msg) {
        SYNC.onPong(msg.clientNanos(), msg.serverMs(), System.nanoTime());
    }
}
