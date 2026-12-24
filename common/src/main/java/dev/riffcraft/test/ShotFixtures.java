package dev.riffcraft.test;

import dev.riffcraft.jam.disc.RiffSong;
import dev.riffcraft.jam.disc.RiffSongFile;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.OpusTrackFile;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TimelineFrame;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 界面截图冒烟（{@link ScreenShots}）用的固定内容（纯数据，单元测试也用）：录音台的夹具状态，以及刻录机导入页用的两个
 * .riffsong（{@code riffcraft-test/} 下，一个合格、一个 9 轨超过默认上限，由 {@link #song} 生成后提交，测试保证一致）。
 */
public final class ShotFixtures {
    private ShotFixtures() {}

    public static final String GOOD = "Midnight Loop.riffsong", NINE = "Nine Track Jam.riffsong";
    public static final String RESOURCE_DIR = "/riffcraft-test/";
    static final String[] NAMES = {"Kai", "Mika", "Ren", "Sora", "Yui", "Aki", "Nao", "Rin", "Taro"};

    /** 一首 tracks 轨的小歌（每轨两帧假 Opus，格式层面只看容器）。 */
    public static RiffSong song(String name, int tracks) {
        List<RiffSong.Track> out = new ArrayList<>();
        for (int i = 0; i < tracks; i++) {
            List<byte[]> frames = List.of(new byte[]{0x10, 0x22, 0x33, (byte) i}, new byte[]{0x11, 0x22, 0x33, (byte) i});
            byte[] timeline = Timeline.encode(List.of(new TimelineFrame(0, false, (byte) 0, 0f, 180f, 0f, 180f, new Vec3(i - 1.5, 0, -2))));
            TrackMeta m = new TrackMeta(new UUID(0, i + 1), RiffSongFile.recorderUuid(NAMES[i]), NAMES[i], "", 0, 1920, 0.8f, false, false,
                    new Vec3(i - 1.5, 0, -2), 180f, "", 0x3366CC, -1, true, new byte[0], "", false);
            out.add(new RiffSong.Track(m, new OpusTrackFile(312, frames).encode(), timeline));
        }
        return new RiffSong(name, 96, 4, true, Direction.NORTH, out, new Credits("Kessoku Band", "Kai", "fixture"), null);
    }

    public static byte[] goodFile() { return RiffSongFile.write(song("Midnight Loop", 2)); }

    public static byte[] nineTrackFile() { return RiffSongFile.write(song("Nine Track Jam", 9)); }

    /** 录音台夹具：me 是队长，第一条音轨是自己录的，其余是成员。 */
    public static Song deskSong(UUID me, String name, int tracks, boolean metronome) {
        Set<UUID> members = new HashSet<>();
        members.add(me);
        List<TrackMeta> list = new ArrayList<>();
        for (int i = 0; i < tracks; i++) {
            UUID rec = i == 0 ? me : new UUID(0x5107, i);
            members.add(rec);
            list.add(new TrackMeta(new UUID(0x7EAC, i), rec, NAMES[i], "", 1000, 48000 * 8, 0.35f + 0.13f * i, i == 3, i == 2,
                    Vec3.ZERO, 0f, "", 0, 0, true, new byte[0], "", false));
        }
        return new Song(new UUID(0x50C6, 1), name, 96, 4, metronome, me, members, list, -1)
                .withCredits(new Credits("Kessoku Band", "Kai", ""));
    }

    /** 某个阶段的状态；recorder 为 null 表示没人在录。 */
    public static SongState state(BlockPos pos, Song song, UUID recorder, RecPhase phase, long phaseStartedAtServerMs) {
        return new SongState(pos, song, recorder, phase, phaseStartedAtServerMs, SongLimits.DEFAULTS);
    }

    /** 每轨的电平表读数（线性峰值），给截图一个有动静的样子。 */
    public static float[] meters(int tracks) {
        float[] m = new float[tracks];
        for (int i = 0; i < tracks; i++) m[i] = (float) Math.pow(10, (-30 + 7 * ((i * 5) % 4) + 3 * i) / 20.0);
        return m;
    }
}
