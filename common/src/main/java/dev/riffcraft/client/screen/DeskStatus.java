package dev.riffcraft.client.screen;

import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongService;
import dev.riffcraft.jam.song.TrackMeta;

import java.util.UUID;
import java.util.function.Function;

/**
 * 录音台状态行（纯逻辑）：谁在录、哪个阶段、还剩几秒、这一阶段走了多少。
 * 倒计时按服务器单调时钟算（客户端用 ClockSync.serverNowMs）；时钟还没对上时只显示阶段，secondsLeft = -1、progress = -1。
 * 各阶段长度与服务器状态机一致：预备拍 = 1 小节，录音 = 1 个 loop，上传 = 超时上限。
 */
public record DeskStatus(RecPhase phase, String recorderName, int secondsLeft, float progress, boolean playing) {

    /**
     * @param synced      客户端时钟是否已与服务器对上
     * @param serverNowMs 此刻的服务器毫秒（synced 为 false 时忽略）
     * @param online      在线玩家 UUID → 名字（不在线返回 null）
     */
    public static DeskStatus of(SongState st, boolean synced, long serverNowMs, Function<UUID, String> online) {
        Song song = st.song();
        boolean playing = song.startedAtServerMs() >= 0;
        if (st.phase() == RecPhase.IDLE || st.recorder() == null) return new DeskStatus(RecPhase.IDLE, "", -1, -1f, playing);
        String name = nameOf(song, st.recorder(), online);
        long len = switch (st.phase()) {
            case COUNT_IN -> song.barMs();
            case RECORDING -> Math.round(song.loopMs());
            // TODO(Task 8)：录音者本机知道真实的上传进度（已发块数 / 总块数），由 Task 8 接上后在录音者那边改用它；
            // 其他人看到的仍是"已用时间 / 超时上限"
            case UPLOADING -> SongService.UPLOAD_TIMEOUT_MS;
            case IDLE -> 0;
        };
        if (!synced || st.phaseStartedAtServerMs() < 0 || len <= 0) return new DeskStatus(st.phase(), name, -1, -1f, playing);
        long elapsed = Math.max(0, serverNowMs - st.phaseStartedAtServerMs());
        long left = Math.max(0, len - elapsed);
        int secs = (int) ((left + 999) / 1000);            // 向上取整：还剩 0.2 秒时显示 1
        float progress = Math.min(1f, (float) elapsed / len);
        return new DeskStatus(st.phase(), name, secs, progress, playing);
    }

    /** 玩家名：在线用当前名字；不在线用他录过的音轨上记的名字；都没有就用 UUID 前 8 位。 */
    public static String nameOf(Song song, UUID player, Function<UUID, String> online) {
        String n = online.apply(player);
        if (n != null && !n.isEmpty()) return n;
        for (TrackMeta t : song.tracks()) if (t.recorder().equals(player) && !t.recorderName().isEmpty()) return t.recorderName();
        return player.toString().substring(0, 8);
    }
}
