package dev.riffcraft.api.event;

import dev.riffcraft.api.SongSource;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/**
 * 服务器上一首歌开始或停止播放时触发（{@link RiffEvents#SONG_PLAYBACK}，API v2，J2 新增，两个加载器通用），在服务器主线程。
 * <p><b>"在放"的定义</b>：歌存着一个开始时刻（loop 位置 0 对应的服务器单调时钟毫秒），≥ 0 = 在放，−1 = 停。
 * <p><b>只报走带变化</b>（transition），不报"在不在"：
 * <ul>
 * <li>playing = true：按"播放"键 / 红石上升沿让停着的歌开始；"回到开头"让在放的歌从头开始（新的开始时刻）；
 *     按"录音"时为了让 loop 0 对齐录音起点而定下的开始时刻（可能在将来，预备拍结束才出声）。
 *     已经在放时再按播放、红石再给信号，不触发。</li>
 * <li>唱机（{@link SongSource#PLAYER}，J3）：放入唱片并开始放 = playing = true；取出唱片（含唱机被拆）、红石下降沿 = playing = false；
 *     红石上升沿让停着的唱机开始 = playing = true。唱机区块载入 / 卸载同样不触发（走 {@link dev.riffcraft.api.RiffCraftApi#currentSongs()}）。</li>
 * <li>playing = false（{@link #getStartedAtServerMs()} 为 −1）：按"停止"键 / 红石下降沿；
 *     录音作废时恢复成原来停着的状态；拆掉一台正在放的录音台。</li>
 * </ul>
 * 区块载入 / 卸载（录音台进出内存）、服务器关闭都<b>不</b>触发；写盘失败（命令被拒）时状态没变，也不触发。
 * <b>例外</b>：录音中（预备拍或录音阶段）卸载录音台所在区块，这条录音作废；如果歌是为了这次录音才开始的
 * （原本停着），开始时刻恢复成停着，这时<b>会</b>报一次 playing = false。
 * 想知道"现在有哪些歌在放"，以 {@link dev.riffcraft.api.RiffCraftApi#currentSongs()} 为准（它包含区块载入后接着放的歌），
 * 不要靠累积事件推算。
 */
public class SongPlaybackEvent {
    private final ServerLevel level;
    private final BlockPos pos;
    private final SongSource source;
    private final UUID songId;
    private final boolean playing;
    private final long startedAtServerMs;

    public SongPlaybackEvent(ServerLevel level, BlockPos pos, SongSource source, UUID songId, boolean playing, long startedAtServerMs) {
        this.level = level;
        this.pos = pos;
        this.source = source;
        this.songId = songId;
        this.playing = playing;
        this.startedAtServerMs = startedAtServerMs;
    }

    /** 录音台所在的世界。 */
    public ServerLevel getLevel() { return level; }

    /** 录音台方块坐标。 */
    public BlockPos getPos() { return pos; }

    /** 来源种类：录音台（{@link SongSource#DESK}）或唱机（{@link SongSource#PLAYER}）。 */
    public SongSource getSource() { return source; }

    public UUID getSongId() { return songId; }

    public boolean isPlaying() { return playing; }

    /** loop 位置 0 对应的服务器单调时钟毫秒（{@code System.nanoTime() / 1_000_000}，不是墙钟）；停止时为 −1。 */
    public long getStartedAtServerMs() { return startedAtServerMs; }
}
