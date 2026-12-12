package dev.riffcraft.jam.play;

import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.platform.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 客户端录音台回放的总装（仅客户端）：由 {@code ClientHooks} 在登录 / 登出 / 每 tick 调用，
 * 由 {@link DeskClient} 转发 SongRemoved 和音轨下发包。投影渲染（Task 10）从 {@link #PLAYBACKS} 取各台的投影状态。
 */
public final class PlaybackClient {
    private PlaybackClient() {}

    /** 解码线程：单条守护线程，整轨解码不占主线程和音频线程。 */
    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "RiffCraft-TrackDecode");
        t.setDaemon(true);
        return t;
    });
    static final TrackCache CACHE = new TrackCache(TrackCache.DEFAULT_CAP_BYTES);
    public static final SongPlaybacks PLAYBACKS = new SongPlaybacks(p -> Platform.get().network().sendToServer(p),
            DECODER, CACHE, ClockClient.SYNC, System::nanoTime, RemoteMix.global());

    public static void onLogin() { PLAYBACKS.clear(); }

    /** 退出：拿掉全部声源；换了服务器，缓存也没用了。 */
    public static void onLogout() {
        PLAYBACKS.clear();
        CACHE.clear();
    }

    /** 每 tick（在 DeskClient.onTick 之后：过期状态已清）：建 / 拆回放、补下载、更新状态。 */
    public static void onTick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            PLAYBACKS.tick(DeskClient.nowMs(), level, null, List.of(), p -> null);
            return;
        }
        List<SongState> states = new ArrayList<>();
        for (DeskStates.Entry e : DeskStates.CLIENT.all()) states.add(e.state());
        PLAYBACKS.tick(DeskClient.nowMs(), level, mc.player.position(), states, p -> facing(level, p));
    }

    /** 录音台朝向（区块没加载 / 不是录音台时为 null，回放按北摆）。 */
    private static Direction facing(ClientLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) return null;
        BlockState s = level.getBlockState(pos);
        return s.hasProperty(HorizontalDirectionalBlock.FACING) ? s.getValue(HorizontalDirectionalBlock.FACING) : null;
    }

    public static void onRemoved(SongPayloads.SongRemoved msg) { PLAYBACKS.onRemoved(msg.pos()); }

    public static void onDataBegin(SongPayloads.TrackDataBegin msg) { PLAYBACKS.onDataBegin(msg, DeskClient.nowMs()); }

    public static void onDataChunk(SongPayloads.TrackDataChunk msg) { PLAYBACKS.onDataChunk(msg, DeskClient.nowMs()); }
}
