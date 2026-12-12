package dev.riffcraft.api.event;

import dev.riffcraft.api.RecordedTrack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/**
 * 服务器上一条新音轨保存成功时触发（{@link RiffEvents#TRACK_RECORDED}，API v2，J2 新增，两个加载器通用）。
 * 每条音轨只触发一次，在音轨文件和 song.json 都写好之后；上传被拒绝、校验失败、写盘失败、录音作废都不触发。
 * 在服务器主线程触发。例：成就"第一次录音"、统计、把录音同步到外部。
 */
public class TrackRecordedEvent {
    private final ServerLevel level;
    private final BlockPos pos;
    private final UUID songId;
    private final RecordedTrack track;
    private final UUID recorder;

    public TrackRecordedEvent(ServerLevel level, BlockPos pos, UUID songId, RecordedTrack track, UUID recorder) {
        this.level = level;
        this.pos = pos;
        this.songId = songId;
        this.track = track;
        this.recorder = recorder;
    }

    /** 录音台所在的世界。 */
    public ServerLevel getLevel() { return level; }

    /** 录音台方块坐标。 */
    public BlockPos getPos() { return pos; }

    public UUID getSongId() { return songId; }

    public RecordedTrack getTrack() { return track; }

    /** 录音者 UUID（等于 {@code getTrack().recorder()}）。 */
    public UUID getRecorder() { return recorder; }
}
