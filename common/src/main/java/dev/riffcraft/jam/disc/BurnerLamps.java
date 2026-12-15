package dev.riffcraft.jam.disc;

import dev.riffcraft.jam.song.SongService.DeskKey;

/**
 * 刻录机的灯（主格方块状态 active / progress，multipart 按它换刻录灯和四颗进度灯，§16）。
 * {@link DiscService} 只在值变了时调用；真实现（{@code DiscBurnerBlock.setLamps}）只改已加载的刻录机主格、值没变不写。
 */
public interface BurnerLamps {
    void set(DeskKey burner, boolean active, int progress);
}
