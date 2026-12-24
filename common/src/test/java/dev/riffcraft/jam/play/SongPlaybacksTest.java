package dev.riffcraft.jam.play;

import dev.riffcraft.api.SongSource;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.SongLimits;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static dev.riffcraft.jam.play.PlaybackFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** 客户端回放总管和唱机：录音台和唱机一起算"最近 2 个热"、取出唱片、来源种类 / 朝向差变了重建。 */
class SongPlaybacksTest {
    private static SongState player(BlockPos pos, UUID song, long startedAt, int yawDelta, int shaN) {
        return new SongState(pos, song(song, startedAt, List.of(meta(UUID.randomUUID(), sha(shaN), 1f, false, false))),
                null, RecPhase.IDLE, -1, SongLimits.DEFAULTS, SongSource.PLAYER, yawDelta);
    }

    private static SongState desk(BlockPos pos, UUID song, long startedAt, int shaN) {
        return new SongState(pos, song(song, startedAt, List.of(meta(UUID.randomUUID(), sha(shaN), 1f, false, false))),
                null, RecPhase.IDLE, -1);
    }

    /**
     * Review Focus 5：录音台 A 在 5 格、唱机 P 在 8 格、录音台 B 在 30 格 → 热的是 {A, P}；B 不挂总线、没有投影、不下载。
     * 往 B 走：B 比 P 近 3 格（没过 4 格滞回）不换；近 5 格换成 {A, B}，P 立刻放掉解码数据。
     */
    @Test void hotLimitCountsDesksAndPlayers() {
        Mgr g = new Mgr();
        Vec3 origin = DESK.getCenter();
        BlockPos a = DESK.offset(0, 0, -5), p = DESK.offset(-8, 0, 0), b = DESK.offset(30, 0, 0);
        UUID sa = UUID.randomUUID(), sp = UUID.randomUUID(), sb = UUID.randomUUID();
        g.cache.put(sa, constant(sha(1), 0.5f, 96_000));
        g.cache.put(sp, constant(sha(2), 0.5f, 96_000));
        long now = g.clk.serverMs();
        SongState[] all = {desk(a, sa, now, 1), player(p, sp, now, 90, 2), desk(b, sb, now, 3)};
        java.util.function.Supplier<Set<BlockPos>> hot = () -> {
            Set<BlockPos> out = new HashSet<>();
            for (BlockPos x : List.of(a, p, b)) if (g.m.get(x).hot()) out.add(x);
            return out;
        };
        g.tick(origin, all);
        assertEquals(Set.of(a, p), hot.get());
        assertTrue(g.m.get(p).hasDecoded(), "the record player plays");
        assertEquals(2, g.bus.sources().length, "only A and P are on the bus");
        assertTrue(g.m.get(b).projections(now).isEmpty(), "cold B shows no projections");
        assertTrue(g.requested().isEmpty(), "cold B does not download");
        // 走到 x = 12.5：P 20.5 格（最远的热）、B 17.5 格，只近 3 格
        g.tick(origin.add(12.5, 0, 0), all);
        assertEquals(Set.of(a, p), hot.get(), "inside the 4-block margin: no swap");
        // x = 13.5：P 21.5、B 16.5，近 5 格
        g.tick(origin.add(13.5, 0, 0), all);
        assertEquals(Set.of(a, b), hot.get());
        assertFalse(g.m.get(p).hasDecoded(), "P drops its PCM at once");
        assertEquals(List.of(all[2].song().tracks().get(0).id()), g.requested(), "now B downloads");
    }

    /** 取出唱片（服务器发 SongRemoved → onRemoved）：同一 tick 里回放没了，声源也离开总线。 */
    @Test void ejectRemovesProjectionsSameTick() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID();
        g.cache.put(song, constant(sha(1), 0.5f, 96_000));
        g.tick(NEAR, player(DESK, song, g.clk.serverMs(), 180, 1));
        assertEquals(1, g.m.get(DESK).projections(g.clk.serverMs()).size());
        g.m.onRemoved(DESK);
        assertNull(g.m.get(DESK));
        assertEquals(0, g.bus.sources().length);
    }

    /** 同一位置从录音台换成唱机（拆了录音台、放了唱机）、或唱机的朝向差变了：回放重建，投影按新的朝向差站。 */
    @Test void kindChangeRebuildsPlayback() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID();
        g.cache.put(song, constant(sha(1), 0.5f, 96_000));
        long now = g.clk.serverMs();
        g.tick(NEAR, desk(DESK, song, now, 1));
        SongPlayback first = g.m.get(DESK);
        assertEquals(SongSource.DESK, first.sourceKind());
        SongState asPlayer = player(DESK, song, now, 90, 1);
        g.tick(NEAR, asPlayer);
        SongPlayback second = g.m.get(DESK);
        assertNotSame(first, second, "same song id, different source kind: rebuilt");
        assertEquals(SongSource.PLAYER, second.sourceKind());
        assertEquals(90, second.yawDelta());
        g.tick(NEAR, asPlayer);
        assertSame(second, g.m.get(DESK), "unchanged state keeps the playback");
        g.tick(NEAR, player(DESK, song, now, 270, 1));
        assertNotSame(second, g.m.get(DESK), "yawDelta changed: rebuilt");
        assertEquals(270, g.m.get(DESK).yawDelta());
        assertEquals(1, g.bus.sources().length, "the old playback left the bus");
    }

    /** 音箱查询：区块没加载（返回 null）保留上一次的路由；加载了但配对不全退回投影；唱机永远不走路由。 */
    @Test void speakerRouteKeepsLastWhenUnloadedAndDropsWhenIncomplete() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID();
        g.cache.put(song, constant(sha(1), 0.5f, 96_000));
        SongState st = desk(DESK, song, g.clk.serverMs(), 1);
        UUID track = st.song().tracks().get(0).id();
        SongPlayback.DeskSpeakers full = new SongPlayback.DeskSpeakers(
                new dev.riffcraft.block.SpeakerPairing.Pair(DESK.offset(2, 0, 0), DESK.offset(-2, 0, 0)),
                net.minecraft.core.Direction.NORTH, false);
        SongPlayback.DeskSpeakers half = new SongPlayback.DeskSpeakers(
                new dev.riffcraft.block.SpeakerPairing.Pair(DESK.offset(2, 0, 0), null), net.minecraft.core.Direction.NORTH, false);
        SongPlayback.DeskSpeakers[] now = {null};
        g.m.speakers(p -> now[0]);
        g.tick(NEAR, st);
        assertNull(g.m.get(DESK).source(track).route(), "nothing known yet: projections");
        now[0] = full;
        g.tick(NEAR, st);
        assertNotNull(g.m.get(DESK).source(track).route());
        now[0] = null;   // 区块没加载
        g.tick(NEAR, st);
        assertNotNull(g.m.get(DESK).source(track).route(), "unloaded chunk keeps the last route");
        now[0] = half;
        g.tick(NEAR, st);
        assertNull(g.m.get(DESK).source(track).route(), "loaded and incomplete: projections");

        // 唱机：查询函数根本不会被问到
        Mgr h = new Mgr();
        h.cache.put(song, constant(sha(2), 0.5f, 96_000));
        h.m.speakers(p -> { throw new AssertionError("record players never ask for speakers"); });
        SongState pl = player(DESK, song, h.clk.serverMs(), 0, 2);
        h.tick(NEAR, pl);
        assertNull(h.m.get(DESK).source(pl.song().tracks().get(0).id()).route());
    }
}
