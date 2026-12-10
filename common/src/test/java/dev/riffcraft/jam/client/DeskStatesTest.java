package dev.riffcraft.jam.client;

import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Song;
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
}
