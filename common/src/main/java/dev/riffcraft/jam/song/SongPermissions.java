package dev.riffcraft.jam.song;

import dev.riffcraft.jam.net.SongPayloads.Op;

import java.util.UUID;

/**
 * 录音台权限（纯函数，不依赖 Minecraft）。
 * <ul>
 * <li>队长（放置者；OP 2 级视同队长）：全部操作。</li>
 * <li>乐队成员：录音、停止录音、播放、停止、回到开头、静音 / 独奏、刻录唱片（§16）；只能调 / 删自己录的音轨。</li>
 * <li>其他人：只能听和看。</li>
 * </ul>
 * 红石控制播放不经过这里（有信号 = 播放，不受权限限制）。
 * "停止录音只能停自己那一条（队长除外）"依赖录音状态，由 SongService 另外判断。
 */
public final class SongPermissions {
    private SongPermissions() {}

    public enum Role { OUTSIDER, MEMBER, LEADER }

    public static Role role(Song song, UUID player, boolean opLevel2) {
        if (opLevel2 || song.leader().equals(player)) return Role.LEADER;
        return song.members().contains(player) ? Role.MEMBER : Role.OUTSIDER;
    }

    /** target 是命令里的目标（音轨或玩家，可为 null）。 */
    public static boolean allowed(Song song, UUID player, boolean opLevel2, Op op, UUID target) {
        return switch (role(song, player, opLevel2)) {
            case LEADER -> true;
            case OUTSIDER -> false;
            case MEMBER -> switch (op) {
                case RECORD, STOP_RECORD, PLAY, STOP, REWIND, MUTE, SOLO, BURN -> true;
                case VOLUME, DELETE_TRACK -> ownsTrack(song, player, target);
                case CLEAR, SET_SETTINGS, RENAME, ADD_MEMBER, REMOVE_MEMBER, SET_CREDITS -> false;
            };
        };
    }

    private static boolean ownsTrack(Song song, UUID player, UUID track) {
        if (track == null) return false;
        for (TrackMeta t : song.tracks()) if (t.id().equals(track)) return t.recorder().equals(player);
        return false;
    }
}
