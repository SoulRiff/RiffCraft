package dev.riffcraft.jam.song;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 一首歌（一台录音台一首）。不可变，改动用 withX 得到新对象。
 * startedAtServerMs：服务器单调时钟（毫秒）下的开始时刻，-1 表示停止。
 * credits：制作信息（§19），刻录时随歌复制进唱片；null 读成 {@link Credits#EMPTY}。
 */
public record Song(UUID id, String name, int bpm, int bars, boolean metronome, UUID leader,
                   Set<UUID> members, List<TrackMeta> tracks, long startedAtServerMs, Credits credits) {
    public static final int SAMPLE_RATE = 48000;

    public Song {
        Objects.requireNonNull(id);
        Objects.requireNonNull(leader);
        name = name == null ? "" : name;
        if (bpm < SongLimits.MIN_BPM || bpm > SongLimits.MAX_BPM) throw new IllegalArgumentException("bpm " + bpm);
        if (bars < SongLimits.MIN_BARS || bars > SongLimits.MAX_BARS) throw new IllegalArgumentException("bars " + bars);
        members = Set.copyOf(members);
        tracks = List.copyOf(tracks);
        credits = credits == null ? Credits.EMPTY : credits;
    }

    /** 没有制作信息的歌（J2 的写法；制作信息为空）。 */
    public Song(UUID id, String name, int bpm, int bars, boolean metronome, UUID leader,
                Set<UUID> members, List<TrackMeta> tracks, long startedAtServerMs) {
        this(id, name, bpm, bars, metronome, leader, members, tracks, startedAtServerMs, Credits.EMPTY);
    }

    /** 新歌：默认 120 BPM、4 小节、开节拍器，队长即放置者。 */
    public static Song create(UUID id, UUID leader) {
        return new Song(id, "", 120, 4, true, leader, Set.of(leader), List.of(), -1L);
    }

    /** 有音轨后 BPM / 拍号 / 长度锁定，想改只能清空全部。 */
    public boolean settingsLocked() { return !tracks.isEmpty(); }

    /** 一个 loop 的采样数（48 kHz，4/4）。 */
    public long loopSamples() { return (long) bars * 4 * 60 * SAMPLE_RATE / bpm; }

    /** 一小节（= 预备拍）的毫秒数，取整。服务器状态机和客户端倒计时共用。 */
    public long barMs() { return Math.round(240_000.0 / bpm); }

    /** 所有音轨的音频总字节。 */
    public long totalBytes() {
        long n = 0;
        for (TrackMeta t : tracks) n += t.bytes();
        return n;
    }

    /** 一个 loop 的毫秒数（不取整）。 */
    public double loopMs() { return loopSamples() * 1000.0 / SAMPLE_RATE; }

    public Song withName(String v) { return new Song(id, v, bpm, bars, metronome, leader, members, tracks, startedAtServerMs, credits); }
    public Song withBpm(int v) { return new Song(id, name, v, bars, metronome, leader, members, tracks, startedAtServerMs, credits); }
    public Song withBars(int v) { return new Song(id, name, bpm, v, metronome, leader, members, tracks, startedAtServerMs, credits); }
    public Song withMetronome(boolean v) { return new Song(id, name, bpm, bars, v, leader, members, tracks, startedAtServerMs, credits); }
    public Song withLeader(UUID v) { return new Song(id, name, bpm, bars, metronome, v, members, tracks, startedAtServerMs, credits); }
    public Song withMembers(Set<UUID> v) { return new Song(id, name, bpm, bars, metronome, leader, v, tracks, startedAtServerMs, credits); }
    public Song withTracks(List<TrackMeta> v) { return new Song(id, name, bpm, bars, metronome, leader, members, v, startedAtServerMs, credits); }
    public Song withStartedAt(long v) { return new Song(id, name, bpm, bars, metronome, leader, members, tracks, v, credits); }

    public Song withCredits(Credits v) { return new Song(id, name, bpm, bars, metronome, leader, members, tracks, startedAtServerMs, v); }

    public Song withTrack(TrackMeta t) {
        List<TrackMeta> l = new ArrayList<>(tracks);
        l.add(t);
        return withTracks(l);
    }

    public Song withoutTrack(UUID trackId) {
        return withTracks(tracks.stream().filter(t -> !t.id().equals(trackId)).toList());
    }
}
