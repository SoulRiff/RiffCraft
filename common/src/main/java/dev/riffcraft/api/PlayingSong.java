package dev.riffcraft.api;

import net.minecraft.core.BlockPos;

import java.util.UUID;

/**
 * 服务器上一首正在放的歌（{@link RiffCraftApi#currentSongs()} 的元素，API v2，J2 新增）。不可变快照，拿到以后不会再变。
 *
 * @param dimension         来源（录音台或唱机）所在维度的 id，如 {@code "minecraft:overworld"}
 * @param pos               来源方块坐标
 * @param source            来源种类：{@link SongSource#DESK} 录音台，{@link SongSource#PLAYER} 唱机（放的是唱片快照）
 * @param songId            歌的 UUID（一台录音台一首）
 * @param name              歌名，可能为空字符串
 * @param bpm               速度（40–240，4/4 拍）
 * @param bars              一轮 loop 的小节数（1–32）
 * @param startedAtServerMs loop 位置 0 对应的服务器单调时钟毫秒（{@code System.nanoTime() / 1_000_000}，不是墙钟）；
 *                          录音预备拍期间可能在将来
 * @param loopSamples       一轮 loop 的采样数（48 kHz）
 * @param trackCount        音轨数
 */
public record PlayingSong(String dimension, BlockPos pos, SongSource source, UUID songId, String name, int bpm, int bars,
                          long startedAtServerMs, long loopSamples, int trackCount) {
    public PlayingSong {
        pos = pos.immutable();
    }
}
