package dev.riffcraft.jam.play;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TrackCacheTest {
    private static TrackCache.Decoded track(String sha, int samples) {
        return new TrackCache.Decoded(sha, 0, new float[samples], List.of(), new byte[0], "");
    }

    private static String sha(int n) { return String.format("%064x", n); }

    /** 按"最近用过"排：放满后先挤掉最久没碰过的；get 算一次使用。 */
    @Test void cacheEvictsLru() {
        UUID song = UUID.randomUUID();
        // 每条 1000 样本 = 4000 字节；上限装得下 3 条
        TrackCache c = new TrackCache(12_500);
        c.put(song, track(sha(1), 1000));
        c.put(song, track(sha(2), 1000));
        c.put(song, track(sha(3), 1000));
        assertEquals(3, c.size());
        assertNotNull(c.get(song, sha(1)));   // 1 变成最近用过 → 2 最旧
        c.put(song, track(sha(4), 1000));
        assertNull(c.get(song, sha(2)), "least recently used is evicted");
        assertNotNull(c.get(song, sha(1)));
        assertNotNull(c.get(song, sha(3)));
        assertNotNull(c.get(song, sha(4)));
        assertTrue(c.bytes() <= 12_500);
    }

    /** 键 = 歌 UUID + sha256：另一首歌里哈希相同的音轨是另一条。 */
    @Test void keyIsSongAndSha() {
        TrackCache c = new TrackCache(1 << 20);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        c.put(a, track(sha(7), 10));
        assertNotNull(c.get(a, sha(7)));
        assertNull(c.get(b, sha(7)));
        assertNotNull(c.get(a, sha(7).toUpperCase()), "hex case does not matter");
    }

    /** 单条比上限还大：不缓存（调用方自己拿着它照样能放），也不把别的挤掉。 */
    @Test void oversizedEntryIsNotCached() {
        UUID song = UUID.randomUUID();
        TrackCache c = new TrackCache(10_000);
        c.put(song, track(sha(1), 1000));
        c.put(song, track(sha(2), 5000));
        assertNull(c.get(song, sha(2)));
        assertNotNull(c.get(song, sha(1)));
    }

    /** 同一键重复放：替换，字节数不重复计。 */
    @Test void replacingKeepsByteCount() {
        UUID song = UUID.randomUUID();
        TrackCache c = new TrackCache(1 << 20);
        c.put(song, track(sha(1), 1000));
        long once = c.bytes();
        c.put(song, track(sha(1), 1000));
        assertEquals(once, c.bytes());
        c.clear();
        assertEquals(0, c.bytes());
        assertEquals(0, c.size());
    }

    @Test void defaultCapIs64Mb() {
        assertEquals(64L << 20, TrackCache.DEFAULT_CAP_BYTES);
    }
}
