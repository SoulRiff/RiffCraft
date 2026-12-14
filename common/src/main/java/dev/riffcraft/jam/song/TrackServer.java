package dev.riffcraft.jam.song;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.TrackDataBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackDataChunk;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * 给客户端下发音轨（SongService 在主线程调用）。
 * <ul>
 * <li><b>缓存</b>：按（歌, 音轨）缓存（歌 id 在录音台库和唱片库之间不重复：都是随机 UUID）"已校验过哈希"的传输字节（opus ++ 时间线），LRU，总字节不超过上限；
 *     同一条音轨只读盘、算哈希一次。单条比上限还大的照发不缓存。删轨 / 清空 / 孤立时由 SongService 逐出。</li>
 * <li><b>去重</b>：同一玩家对同一首歌的同一音轨 {@value #DUPLICATE_WINDOW_MS} ms 内的重复请求直接拒绝
 *     （分块在一次调用里全部交给网络层，这个窗口也覆盖了"还在发"的情况，不另设队列）。</li>
 * </ul>
 */
final class TrackServer {
    static final long DEFAULT_CACHE_BYTES = 32L << 20;
    static final long DUPLICATE_WINDOW_MS = 10_000;

    /** 已校验的传输数据：bytes = opus ++ 时间线。 */
    record Transfer(byte[] bytes, int timelineLength, String sha256) {}

    private record Key(UUID song, UUID track) {}

    /** 去重键带上歌：刻录保留音轨 id，录音台的歌和它的唱片会有相同的音轨 id。 */
    private record Recent(UUID player, UUID song, UUID track) {}

    private final long capBytes;
    private final LinkedHashMap<Key, Transfer> cache = new LinkedHashMap<>(16, 0.75f, true);   // 访问顺序 = LRU
    private long cachedBytes;
    private final Map<Recent, Long> recent = new HashMap<>();

    TrackServer(long capBytes) {
        this.capBytes = capBytes;
    }

    /**
     * 发 TrackDataBegin + 全部分块给 player。null = 发了；否则是拒绝原因。
     * store 由调用方按来源传入（录音台的歌库，或唱片快照库的只读视图）；这里只读不写。
     */
    String serve(UUID player, SongStore store, UUID song, TrackMeta t, long now, BiConsumer<UUID, CustomPacketPayload> send) {
        Recent r = new Recent(player, song, t.id());
        Long last = recent.get(r);
        if (last != null && now - last < DUPLICATE_WINDOW_MS) return "duplicate request";
        recent.put(r, now);   // 失败的请求也记下：坏文件不会被反复读盘
        Transfer x = transfer(store, song, t);
        if (x == null) return "cannot read track";
        try {
            List<byte[]> chunks = SongPayloads.split(x.bytes(), SongPayloads.CHUNK_BYTES);
            TrackDataBegin begin = new TrackDataBegin(song, t.id(), x.bytes().length, chunks.size(), x.sha256(),
                    x.timelineLength(), t.skinPng(), t.skinTextures());
            send.accept(player, begin);
            for (int i = 0; i < chunks.size(); i++) send.accept(player, new TrackDataChunk(t.id(), i, chunks.get(i)));
            return null;
        } catch (RuntimeException e) {   // 磁盘上的数据不满足包的约束（被人改过）
            RiffCraft.LOG.warn("Cannot serve track {} of song {}: {}", t.id(), song, e.toString());
            return "cannot serve track";
        }
    }

    /** 取已校验的传输数据：先查缓存，没有就读盘并校验哈希。读不到或哈希不符返回 null（不缓存）。 */
    Transfer transfer(SongStore store, UUID song, TrackMeta t) {
        Key k = new Key(song, t.id());
        Transfer hit = cache.get(k);
        if (hit != null) return hit;
        byte[] all;
        int tl;
        try {
            byte[] opus = store.readTrack(song, t.id());
            byte[] timeline = store.readTimeline(song, t.id());
            all = new byte[opus.length + timeline.length];
            System.arraycopy(opus, 0, all, 0, opus.length);
            System.arraycopy(timeline, 0, all, opus.length, timeline.length);
            tl = timeline.length;
        } catch (RuntimeException e) {
            RiffCraft.LOG.warn("Cannot read track {} of song {}: {}", t.id(), song, e.toString());
            return null;
        }
        String sha = ChunkAssembler.sha256Hex(all);
        if (!sha.equalsIgnoreCase(t.sha256())) {
            RiffCraft.LOG.warn("Track {} of song {} is corrupt on disk (hash mismatch)", t.id(), song);
            return null;
        }
        Transfer x = new Transfer(all, tl, sha);
        if (all.length <= capBytes) {
            cache.put(k, x);
            cachedBytes += all.length;
            Iterator<Map.Entry<Key, Transfer>> it = cache.entrySet().iterator();
            while (cachedBytes > capBytes && it.hasNext()) {   // 从最久没用的开始挤
                Map.Entry<Key, Transfer> e = it.next();
                cachedBytes -= e.getValue().bytes().length;
                it.remove();
            }
        }
        return x;
    }

    void evict(UUID song, UUID track) {
        Transfer x = cache.remove(new Key(song, track));
        if (x != null) cachedBytes -= x.bytes().length;
    }

    void evictSong(UUID song) {
        Iterator<Map.Entry<Key, Transfer>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Key, Transfer> e = it.next();
            if (e.getKey().song().equals(song)) {
                cachedBytes -= e.getValue().bytes().length;
                it.remove();
            }
        }
    }

    /** 清掉过了去重窗口的记录（SongService 定期调用）。 */
    void prune(long now) {
        recent.values().removeIf(t -> now - t >= DUPLICATE_WINDOW_MS);
    }

    /** 玩家下线：清掉他的去重记录。 */
    void forget(UUID player) {
        recent.keySet().removeIf(r -> r.player().equals(player));
    }

    int cachedTracks() { return cache.size(); }
    long cachedBytes() { return cachedBytes; }
    boolean isCached(UUID song, UUID track) { return cache.containsKey(new Key(song, track)); }
    int recentRequests() { return recent.size(); }
}
