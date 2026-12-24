package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.song.Song;
import net.minecraft.core.Direction;

import java.util.Objects;
import java.util.UUID;

/**
 * 一张唱片里那首歌的不可变快照：歌 id 就是唱片 id，没有成员、不在播放（startedAtServerMs == -1），
 * leader 是刻录者或导入者。deskFacing 是刻录时录音台的朝向（投影按它旋转）。
 */
public record DiscSnapshot(UUID discId, Song song, Direction deskFacing) {
    public DiscSnapshot {
        Objects.requireNonNull(discId);
        Objects.requireNonNull(song);
        Objects.requireNonNull(deskFacing);
        if (!song.id().equals(discId)) throw new IllegalArgumentException("song id != disc id");
        if (song.startedAtServerMs() != -1L) throw new IllegalArgumentException("snapshot must be stopped");
        if (!song.members().isEmpty()) throw new IllegalArgumentException("snapshot has no members");
        if (deskFacing.getAxis().isVertical()) throw new IllegalArgumentException("deskFacing must be horizontal");
    }
}
