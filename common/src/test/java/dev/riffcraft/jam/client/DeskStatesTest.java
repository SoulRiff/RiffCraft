package dev.riffcraft.jam.client;

import dev.riffcraft.api.SongSource;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SongLimits;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** 客户端录音台状态表：存、替换、删除、过期。 */
class DeskStatesTest {
    static final BlockPos A = new BlockPos(1, 64, 2), B = new BlockPos(-5, 70, 9);
    static final UUID LEADER = new UUID(0, 1);

    static SongState state(BlockPos pos, String name) {
        return new SongState(pos, Song.create(new UUID(9, pos.hashCode()), LEADER).withName(name), null, RecPhase.IDLE, -1);
    }

    @Test
    void storesByPos() {
        DeskStates s = new DeskStates();
        assertNull(s.get(A));
        s.put(state(A, "a"), 1000);
        s.put(state(B, "b"), 1000);
        assertEquals("a", s.get(A).song().name());
        assertEquals("b", s.get(B).song().name());
        assertEquals(2, s.size());
        assertEquals(1000, s.entry(A).receivedMs());
    }

    @Test
    void replacesOlderStateAndRefreshesTime() {
        DeskStates s = new DeskStates();
        s.put(state(A, "old"), 1000);
        s.put(state(A, "new"), 4000);
        assertEquals("new", s.get(A).song().name());
        assertEquals(4000, s.entry(A).receivedMs());
        assertEquals(1, s.size());
    }

    @Test
    void removes() {
        DeskStates s = new DeskStates();
        s.put(state(A, "a"), 1000);
        s.remove(A);
        assertNull(s.get(A));
        s.remove(B);   // 没有的也不报错
        assertEquals(0, s.size());
        s.put(state(B, "b"), 1000);
        s.clear();
        assertEquals(0, s.size());
    }

    @Test
    void staleAfterFiveSecondsWithoutUpdate() {
        DeskStates s = new DeskStates();
        s.put(state(A, "a"), 1000);
        assertTrue(s.fresh(A, 1000 + DeskStates.STALE_MS));
        assertFalse(s.fresh(A, 1001 + DeskStates.STALE_MS));
        assertFalse(s.fresh(B, 1000), "missing is not fresh");
        s.put(state(A, "a"), 7000);
        assertTrue(s.fresh(A, 7000 + DeskStates.STALE_MS));
        s.put(state(B, "b"), 9000);
        s.pruneStale(12_001 + 1);   // A 在 12001 之后过期，B 还新
        assertNull(s.get(A));
        assertNotNull(s.get(B));
    }

    @Test
    void storedPosIsImmutable() {
        DeskStates s = new DeskStates();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(1, 64, 2);
        s.put(state(m, "a"), 0);
        m.set(0, 0, 0);
        assertNotNull(s.get(A), "a mutable pos in a packet must not corrupt the key");
    }

    @Test
    void screenClosesWhenRemovedStaleOrNeverArrived() {
        DeskStates s = new DeskStates();
        // 刚打开、状态还没到：5 秒内等着，之后关
        assertFalse(s.shouldClose(A, false, 1000, 1000 + DeskStates.STALE_MS));
        assertTrue(s.shouldClose(A, false, 1000, 1001 + DeskStates.STALE_MS));
        // 到了就不关
        s.put(state(A, "a"), 2000);
        assertFalse(s.shouldClose(A, false, 1000, 6000));
        assertFalse(s.shouldClose(A, true, 1000, 7000));
        // 过期：关
        assertTrue(s.shouldClose(A, true, 1000, 7001));
        // 被拆（见过、现在没了）：立即关
        s.put(state(A, "a"), 8000);
        s.remove(A);
        assertTrue(s.shouldClose(A, true, 1000, 8001));
    }

    /** 录音台面板只给 DESK：同一位置的状态变成唱机的（拆了录音台、放上唱机）就关，不让只读的唱片歌出现在录音台面板里。 */
    @Test
    void screenClosesForRecordPlayerState() {
        DeskStates s = new DeskStates();
        SongState desk = state(A, "a");
        s.put(new SongState(A, desk.song(), null, RecPhase.IDLE, -1, SongLimits.DEFAULTS, SongSource.PLAYER, 90), 2000);
        assertTrue(s.shouldClose(A, true, 1000, 2001), "a record player has no panel");
        s.put(desk, 3000);
        assertFalse(s.shouldClose(A, true, 1000, 3001));
    }

    @Test
    void entryFromBeforeOpeningCountsAsNotYetReceived() {
        DeskStates s = new DeskStates();
        s.put(state(A, "old"), 1000);       // 上次打开时留下的，早已过期
        long opened = 20_000;
        assertFalse(s.shouldClose(A, false, opened, opened + 50), "grace period still applies");
        assertFalse(s.shouldClose(A, false, opened, opened + DeskStates.STALE_MS));
        assertTrue(s.shouldClose(A, false, opened, opened + DeskStates.STALE_MS + 1), "nothing new arrived in 5 s");
        assertFalse(s.receivedSince(A, opened));
        s.put(state(A, "new"), opened + 100);
        assertTrue(s.receivedSince(A, opened));
        assertFalse(s.shouldClose(A, true, opened, opened + 200));
    }

    @Test
    void tickPrunesAtMostOncePerSecond() {
        DeskStates s = new DeskStates();
        Object level = new Object();
        s.tick(0, level);
        s.put(state(A, "a"), 0);
        s.tick(DeskStates.STALE_MS + 1, level);       // 过期且距上次清理超过 1 秒：清掉
        assertNull(s.get(A));
        s.put(state(B, "b"), 0);
        s.tick(DeskStates.STALE_MS + 500, level);     // 已过期，但距上次清理不到 1 秒：先不清
        assertNotNull(s.get(B));
        s.tick(DeskStates.STALE_MS + 1001, level);
        assertNull(s.get(B));
    }

    @Test
    void tickClearsWhenTheClientLevelChanges() {
        DeskStates s = new DeskStates();
        Object overworld = new Object(), nether = new Object();
        s.tick(0, overworld);
        s.put(state(A, "a"), 0);
        s.tick(10, overworld);
        assertNotNull(s.get(A), "same level: kept");
        s.tick(20, nether);
        assertNull(s.get(A), "another dimension: same block pos means another desk");
        s.put(state(B, "b"), 20);
        s.tick(30, null);                              // 退回标题画面
        assertEquals(0, s.size());
    }
}
