package dev.riffcraft.jam.play;

import dev.riffcraft.jam.song.TimelineFrame;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 客户端：解码好的音轨（整轨单声道 float PCM + 时间线 + 录音者皮肤）。键 = 歌 UUID + 音轨 sha256，
 * LRU，总量不超过上限（默认 {@value #DEFAULT_CAP_BYTES} 字节 = 64 MB）。走开再走回来不用重新下载、重新解码。
 * <p>64 MB ≈ 350 秒单声道 PCM：一台装满的录音台（8 轨 × 60 秒 ≈ 92 MB）装不下，这是计划定的上限，有意不加大。
 * 被挤出缓存的音轨如果还在某台录音台的回放里用，回放自己拿着引用照样能放；只是走开再回来时要重新下载、解码。
 * 单条比上限还大的不缓存。
 * <p>只在客户端主线程用（解码线程把结果交回主线程后才放进来），不加锁。
 */
public final class TrackCache {
    public static final long DEFAULT_CAP_BYTES = 64L << 20;
    /** 每条的固定开销估计（对象头、键、列表）。 */
    static final int ENTRY_OVERHEAD = 64;
    /** 每个时间线帧的内存估计（record + Vec3）。 */
    static final int FRAME_BYTES = 64;

    /**
     * 一条解码好的音轨（不可变，音频线程只读 pcm）。pcm[i] 是 loop 位置 startSample + i 的样本；
     * timeline 的 samplePos 也相对音轨起点；skinPng / skinTextures 来自 TrackDataBegin（投影渲染用）。
     */
    public record Decoded(String sha256, int startSample, float[] pcm, List<TimelineFrame> timeline,
                          byte[] skinPng, String skinTextures) {
        public Decoded {
            sha256 = sha256.toLowerCase(Locale.ROOT);
            timeline = List.copyOf(timeline);
            skinPng = skinPng == null ? new byte[0] : skinPng;
            skinTextures = skinTextures == null ? "" : skinTextures;
        }

        long sizeBytes() {
            return (long) pcm.length * Float.BYTES + (long) timeline.size() * FRAME_BYTES + skinPng.length
                    + 2L * skinTextures.length() + ENTRY_OVERHEAD;
        }
    }

    private record Key(UUID song, String sha256) {}

    private final long capBytes;
    private final LinkedHashMap<Key, Decoded> map = new LinkedHashMap<>(16, 0.75f, true);   // 访问顺序 = LRU
    private long bytes;

    public TrackCache(long capBytes) { this.capBytes = capBytes; }

    /** 没有为 null；命中算一次使用。 */
    public Decoded get(UUID song, String sha256) {
        return map.get(new Key(song, sha256.toLowerCase(Locale.ROOT)));
    }

    public void put(UUID song, Decoded d) {
        long size = d.sizeBytes();
        if (size > capBytes) return;
        Decoded old = map.put(new Key(song, d.sha256()), d);
        if (old != null) bytes -= old.sizeBytes();
        bytes += size;
        Iterator<Map.Entry<Key, Decoded>> it = map.entrySet().iterator();
        while (bytes > capBytes && it.hasNext()) {   // 从最久没用的开始挤
            bytes -= it.next().getValue().sizeBytes();
            it.remove();
        }
    }

    public void clear() {
        map.clear();
        bytes = 0;
    }

    public int size() { return map.size(); }

    public long bytes() { return bytes; }
}
