package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.song.Credits;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.Direction;
import net.minecraft.world.item.DyeColor;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * 一首可以写进 / 读出 .riffsong 文件的歌：公开部分（歌名、速度、长度、节拍器、录音台朝向）加每轨的音频与时间线。
 * 不含歌 id、队长、成员（这些在导入时由服务器重新生成）。
 * credits 是制作信息、labelColor 是唱片标签的染料（§19，文件里存染料名），都是 v1 里的可选字段。
 */
public record RiffSong(String name, int bpm, int bars, boolean metronome, Direction deskFacing, List<Track> tracks,
                       Credits credits, DyeColor labelColor) {
    public RiffSong {
        name = name == null ? "" : name;
        Objects.requireNonNull(deskFacing);
        tracks = List.copyOf(tracks);
        credits = credits == null ? Credits.EMPTY : credits;
        labelColor = labelColor == null ? LabelColors.DEFAULT : labelColor;
    }

    /** 没有制作信息、默认标签颜色。 */
    public RiffSong(String name, int bpm, int bars, boolean metronome, Direction deskFacing, List<Track> tracks) {
        this(name, bpm, bars, metronome, deskFacing, tracks, Credits.EMPTY, LabelColors.DEFAULT);
    }

    /** 换标签颜色（导出时用手上那张唱片物品的颜色）。 */
    public RiffSong withLabelColor(DyeColor dye) {
        return new RiffSong(name, bpm, bars, metronome, deskFacing, tracks, credits, dye);
    }

    /**
     * 一条音轨：meta.skinPng 就是文件里的皮肤段；opus 是 {@code OpusTrackFile} 的字节，timeline 是 {@code Timeline} 的字节。
     * 读出时 meta.id 随机生成、meta.recorder 由录音者名字派生、sha256 和 bytes 按 opus ++ timeline 重新计算。
     */
    public record Track(TrackMeta meta, byte[] opus, byte[] timeline) {
        public Track {
            Objects.requireNonNull(meta);
            opus = opus.clone();   // 防御性拷贝：record 要保持不可变
            timeline = timeline.clone();
        }

        @Override public byte[] opus() { return opus.clone(); }

        @Override public byte[] timeline() { return timeline.clone(); }

        /** 不拷贝的长度（检查上限时用）。 */
        public int audioBytes() { return opus.length + timeline.length; }

        // 数组字段：默认的 record equals 比引用，这里按内容比
        @Override public boolean equals(Object o) {
            return o instanceof Track t && meta.equals(t.meta) && Arrays.equals(opus, t.opus)
                    && Arrays.equals(timeline, t.timeline);
        }

        @Override public int hashCode() {
            return (meta.hashCode() * 31 + Arrays.hashCode(opus)) * 31 + Arrays.hashCode(timeline);
        }

        @Override public String toString() {
            return "Track[" + meta + ", opus " + opus.length + "B, timeline " + timeline.length + "B]";
        }
    }
}
