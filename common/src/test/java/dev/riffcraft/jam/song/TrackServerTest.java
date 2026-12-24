package dev.riffcraft.jam.song;

import dev.riffcraft.jam.net.ChunkAssembler;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TrackServerTest {
    @TempDir Path dir;
    static final UUID SONG = new UUID(5, 5);

    /** 写一条约 size 字节的音轨到盘上，返回带正确哈希的元数据。 */
    TrackMeta write(SongStore store, int size, boolean corrupt) {
        UUID id = UUID.randomUUID();
        byte[] opus = new OpusTrackFile(0, List.of(new byte[size])).encode();
        byte[] tl = Timeline.encode(List.of(new TimelineFrame(0, true, (byte) 1, 0f, 0f, 0f, 0f, Vec3.ZERO)));
        byte[] all = new byte[opus.length + tl.length];
        System.arraycopy(opus, 0, all, 0, opus.length);
        System.arraycopy(tl, 0, all, opus.length, tl.length);
        store.writeTrack(SONG, id, opus);
        store.writeTimeline(SONG, id, tl);
        String sha = corrupt ? "00".repeat(32) : ChunkAssembler.sha256Hex(all);
        return new TrackMeta(id, UUID.randomUUID(), "p", sha, all.length, 48000, 1f, false, false, Vec3.ZERO, 0f,
                "", 0, 0, true, new byte[0], "", false);
    }

    @Test
    void lruWithinByteCap() {
        SongStore store = new SongStore(dir);
        TrackMeta a = write(store, 1000, false), b = write(store, 1000, false), c = write(store, 1000, false);
        TrackServer ts = new TrackServer(2 * a.bytes() + 100);
        assertNotNull(ts.transfer(store, SONG, a));
        assertNotNull(ts.transfer(store, SONG, b));
        assertNotNull(ts.transfer(store, SONG, a));   // a 变成最近用过
        assertNotNull(ts.transfer(store, SONG, c));   // 挤掉 b
        assertEquals(2, ts.cachedTracks());
        assertTrue(ts.isCached(SONG, a.id()));
        assertFalse(ts.isCached(SONG, b.id()));
        assertTrue(ts.isCached(SONG, c.id()));
        assertTrue(ts.cachedBytes() <= 2 * a.bytes() + 100);
    }

    @Test
    void oversizedTransferServedButNotCached() {
        SongStore store = new SongStore(dir);
        TrackMeta a = write(store, 1000, false);
        TrackServer ts = new TrackServer(10);
        assertNotNull(ts.transfer(store, SONG, a));
        assertEquals(0, ts.cachedTracks());
    }

    @Test
    void hashMismatchIsNotServedOrCached() {
        SongStore store = new SongStore(dir);
        TrackMeta bad = write(store, 1000, true);
        TrackServer ts = new TrackServer(1 << 20);
        assertNull(ts.transfer(store, SONG, bad));
        assertEquals(0, ts.cachedTracks());
    }

    @Test
    void evictSongDropsOnlyThatSong() {
        SongStore store = new SongStore(dir);
        TrackMeta a = write(store, 100, false);
        TrackServer ts = new TrackServer(1 << 20);
        ts.transfer(store, SONG, a);
        ts.evictSong(new UUID(6, 6));
        assertEquals(1, ts.cachedTracks());
        ts.evictSong(SONG);
        assertEquals(0, ts.cachedTracks());
        assertEquals(0, ts.cachedBytes());
    }

    @Test
    void duplicateWindowAndPrune() {
        SongStore store = new SongStore(dir);
        TrackMeta a = write(store, 100, false);
        TrackServer ts = new TrackServer(1 << 20);
        List<Object> sent = new ArrayList<>();
        UUID p = new UUID(1, 1);
        assertNull(ts.serve(p, store, SONG, a, 0, (who, msg) -> sent.add(msg)));
        assertEquals("duplicate request", ts.serve(p, store, SONG, a, 9_999, (who, msg) -> sent.add(msg)));
        ts.prune(10_000);
        assertEquals(0, ts.recentRequests());
        ts.forget(p);
        assertNull(ts.serve(p, store, SONG, a, 10_000, (who, msg) -> sent.add(msg)));
        ts.forget(p);
        assertEquals(0, ts.recentRequests());
    }

    @Test
    void duplicateWindowIsPerSong() {
        // 刻录保留音轨 id：录音台的歌和它的唱片共用同一个音轨 id，两边都要能下发
        SongStore store = new SongStore(dir);
        TrackMeta a = write(store, 100, false);
        UUID disc = new UUID(6, 6);
        store.writeTrack(disc, a.id(), store.readTrack(SONG, a.id()));
        store.writeTimeline(disc, a.id(), store.readTimeline(SONG, a.id()));
        TrackServer ts = new TrackServer(1 << 20);
        List<Object> sent = new ArrayList<>();
        UUID p = new UUID(1, 1);
        assertNull(ts.serve(p, store, SONG, a, 0, (who, msg) -> sent.add(msg)));
        assertNull(ts.serve(p, store, disc, a, 1, (who, msg) -> sent.add(msg)), "same track id on another song is served");
        assertEquals("duplicate request", ts.serve(p, store, SONG, a, 2, (who, msg) -> sent.add(msg)));
        assertEquals("duplicate request", ts.serve(p, store, disc, a, 3, (who, msg) -> sent.add(msg)));
    }
}
