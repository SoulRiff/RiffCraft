package dev.riffcraft.api.event;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/**
 * 服务器上一首歌开始或停止播放时触发（{@link RiffEvents#SONG_PLAYBACK}，API v2，J2 新增，两个加载器通用），在服务器主线程。
 * <p><b>"在放"的定义</b>：歌存着一个开始时刻（loop 位置 0 对应的服务器单调时钟毫秒），≥ 0 = 在放，−1 = 停。
 * 只要一台已载入的录音台的开始时刻变了，就触发一次，所以把收到的事件按 (维度, 坐标) 累积起来，
 * 结果总是和 {@link dev.riffcraft.api.RiffCraftApi#currentSongs()} 一致：
 * <ul>
 * <li>playing = true：按"播放"键 / 红石上升沿让停着的歌开始；"回到开头"让在放的歌从头开始（新的开始时刻）；
 *     按"录音"时为了让 loop 0 对齐录音起点而定下的开始时刻（可能在将来，预备拍结束才出声）；
 *     区块载入时登记一首在放的歌（服务器重启后从头接着放）。已经在放时再按播放、红石再给信号，不触发。</li>
 * <li>playing = false（{@link #getStartedAtServerMs()} 为 −1）：按"停止"键 / 红石下降沿；
 *     录音作废时恢复成原来停着的状态；拆掉录音台或区块卸载时这首歌正在放。</li>
 * </ul>
 * 写盘失败（命令被拒）时状态没变，不触发。
 */
public class SongPlaybackEvent {
    private final ServerLevel level;
    private final BlockPos pos;
    private final UUID songId;
    private final boolean playing;
    private final long startedAtServerMs;

    public SongPlaybackEvent(ServerLevel level, BlockPos pos, UUID songId, boolean playing, long startedAtServerMs) {
        this.level = level;
        this.pos = pos;
        this.songId = songId;
        this.playing = playing;
        this.startedAtServerMs = startedAtServerMs;
    }

    /** 录音台所在的世界。 */
    public ServerLevel getLevel() { return level; }

    /** 录音台方块坐标。 */
    public BlockPos getPos() { return pos; }

    public UUID getSongId() { return songId; }

    public boolean isPlaying() { return playing; }

    /** loop 位置 0 对应的服务器单调时钟毫秒（{@code System.nanoTime() / 1_000_000}，不是墙钟）；停止时为 −1。 */
    public long getStartedAtServerMs() { return startedAtServerMs; }
}
