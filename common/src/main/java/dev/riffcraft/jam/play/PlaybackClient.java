package dev.riffcraft.jam.play;

import dev.riffcraft.block.RecordingDeskBlock;
import dev.riffcraft.block.RecordingDeskBlockEntity;
import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.record.ArmClient;
import dev.riffcraft.platform.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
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
            DECODER, CACHE, ClockClient.SYNC, RemoteMix.global());

    static {
        PLAYBACKS.offsets(dev.riffcraft.jam.client.PlayerOffsetsClient::get);
        PLAYBACKS.speakers(PlaybackClient::speakersAt);
    }

    /**
     * 录音台主机的音箱：读客户端的方块实体（更新标签同步来的配对，只有音箱有效）。区块没加载 / 方块实体没到 / 不是录音台时返回 null，
     * 由回放保留上一次的路由；加载了就照实返回（配对不完整 = 退回投影）。
     */
    private static SongPlayback.DeskSpeakers speakersAt(BlockPos pos) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !level.hasChunkAt(pos)) return null;
        if (!(level.getBlockEntity(pos) instanceof RecordingDeskBlockEntity be)) return null;
        BlockState st = level.getBlockState(pos);
        if (!st.hasProperty(RecordingDeskBlock.FACING)) return null;
        return new SongPlayback.DeskSpeakers(be.speakers(), st.getValue(RecordingDeskBlock.FACING),
                ArmClient.unattenuatedAt(pos));
    }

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
            PLAYBACKS.tick(DeskClient.nowMs(), level, null, List.of());
            return;
        }
        List<SongState> states = new ArrayList<>();
        for (DeskStates.Entry e : DeskStates.CLIENT.all()) states.add(e.state());
        PLAYBACKS.tick(DeskClient.nowMs(), level, mc.player.position(), states);
    }

    public static void onRemoved(SongPayloads.SongRemoved msg) { PLAYBACKS.onRemoved(msg.pos()); }

    public static void onDataBegin(SongPayloads.TrackDataBegin msg) { PLAYBACKS.onDataBegin(msg, DeskClient.nowMs()); }

    public static void onDataChunk(SongPayloads.TrackDataChunk msg) { PLAYBACKS.onDataChunk(msg, DeskClient.nowMs()); }
}
