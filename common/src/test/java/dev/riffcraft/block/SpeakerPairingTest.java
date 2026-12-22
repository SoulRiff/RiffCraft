package dev.riffcraft.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 主机与监听音箱配对的纯逻辑。
 * 左右约定：站在主机正面前面、面对主机看过去的玩家的左右（和 MultiblockShape 的"右" = facing.getCounterClockWise() 一致）。
 * 朝北的主机正面朝 -z，玩家站在它北边面朝南，他的右手边是 -x（西），左手边是 +x（东）；
 * lateral 是"右"轴上的分量：右为正、左为负。
 */
class SpeakerPairingTest {
    static final BlockPos HOST = new BlockPos(0, 0, 0);
    static final Direction N = Direction.NORTH;

    static BlockPos p(int x, int y, int z) { return new BlockPos(x, y, z); }

    @Test
    void lateralIsNegativeOnThePlayersLeft() {
        // 朝北：玩家面朝南，左手边 = +x → lateral 为负；右手边 = -x → 为正
        assertTrue(SpeakerPairing.lateral(HOST, N, new Vec3(2.5, 0.5, 0.5)) < 0, "east is the left of a player facing a north-facing desk");
        assertTrue(SpeakerPairing.lateral(HOST, N, new Vec3(-1.5, 0.5, 0.5)) > 0);
        assertEquals(0, SpeakerPairing.lateral(HOST, N, new Vec3(0.5, 3, 0.5)), 1e-9);
        assertEquals(-2, SpeakerPairing.lateral(HOST, N, new Vec3(2.5, 0.5, 0.5)), 1e-9);
    }

    @Test
    void lateralRotatesWithFacing() {
        Vec3 east = new Vec3(2.5, 0.5, 0.5);
        double n = SpeakerPairing.lateral(HOST, Direction.NORTH, east);
        double s = SpeakerPairing.lateral(HOST, Direction.SOUTH, east);
        assertEquals(-n, s, 1e-9);
        assertNotEquals(0, n);
        // 朝东：玩家站在东边面朝西，右手边 = -z（北），用 z 轴；x 方向不再有分量
        assertEquals(0, SpeakerPairing.lateral(HOST, Direction.EAST, east), 1e-9);
        assertEquals(2, SpeakerPairing.lateral(HOST, Direction.EAST, new Vec3(0.5, 0.5, -1.5)), 1e-9);
        assertEquals(-2, SpeakerPairing.lateral(HOST, Direction.EAST, new Vec3(0.5, 0.5, 2.5)), 1e-9);
    }

    @Test
    void picksNearestEachSide() {
        // 朝北：左 = +x（东），右 = -x（西）
        var pair = SpeakerPairing.choose(HOST, N, List.of(p(2, 0, 0), p(1, 0, 0), p(-2, 0, 0), p(-1, 0, 0)), List.of());
        assertEquals(p(1, 0, 0), pair.left());
        assertEquals(p(-1, 0, 0), pair.right());
        assertTrue(pair.complete());
    }

    @Test
    void ignoresDirectlyInFrontAndOutOfRange() {
        assertFalse(SpeakerPairing.choose(HOST, N, List.of(p(0, 0, -1), p(0, 1, 0)), List.of()).complete());
        assertNull(SpeakerPairing.choose(HOST, N, List.of(p(3, 0, 0)), List.of()).left());
        assertNull(SpeakerPairing.choose(HOST, N, List.of(p(0, 3, 0), p(-1, -3, 0)), List.of()).right());
        // 范围是每轴差 ≤ 2 的立方：(-1, 2, -2) 算右（朝北 -x = 右）
        assertEquals(p(-1, 2, -2), SpeakerPairing.choose(HOST, N, List.of(p(-1, 2, -2)), List.of()).right());
    }

    @Test
    void tieBreaksLexicographically() {
        var pair = SpeakerPairing.choose(HOST, N, List.of(p(1, 0, 1), p(1, 0, -1)), List.of());
        assertEquals(p(1, 0, -1), pair.left());
        var pair2 = SpeakerPairing.choose(HOST, N, List.of(p(1, 1, 0), p(1, -1, 0)), List.of());
        assertEquals(p(1, -1, 0), pair2.left());
    }

    @Test
    void sharedSpeakerGoesToNearestHost() {
        BlockPos a = p(0, 0, 0), b = p(3, 0, 0), speaker = p(2, 0, 0);
        var forA = SpeakerPairing.choose(a, N, List.of(speaker), List.of(b));
        var forB = SpeakerPairing.choose(b, N, List.of(speaker), List.of(a));
        assertNull(forA.left());
        assertNull(forA.right());
        assertEquals(speaker, forB.right());     // 朝北：B 的西边（-x）是右
        // 同距：主机坐标字典序小的拿
        var tieA = SpeakerPairing.choose(p(0, 0, 0), N, List.of(p(1, 0, 0)), List.of(p(2, 0, 0)));
        var tieB = SpeakerPairing.choose(p(2, 0, 0), N, List.of(p(1, 0, 0)), List.of(p(0, 0, 0)));
        assertEquals(p(1, 0, 0), tieA.left());
        assertNull(tieB.right());
    }

    @Test
    void otherHostOutOfRangeOfTheSpeakerDoesNotClaimIt() {
        // 另一台主机离音箱超过 2 格：不算竞争
        var pair = SpeakerPairing.choose(HOST, N, List.of(p(2, 0, 0)), List.of(p(5, 0, 0)));
        assertEquals(p(2, 0, 0), pair.left());
    }

    @Test
    void removingSpeakerUnpairs() {
        var full = SpeakerPairing.choose(HOST, N, List.of(p(1, 0, 0), p(-1, 0, 0)), List.of());
        assertTrue(full.complete());
        var after = SpeakerPairing.choose(HOST, N, List.of(p(1, 0, 0)), List.of());
        assertFalse(after.complete());
        assertNull(after.right());
    }

    @Test
    void unloadedStoredSpeakerIsKept() {
        BlockPos far = p(-2, 0, 0);          // 已存的右音箱，区块没加载，扫描看不到
        var stored = new SpeakerPairing.Pair(p(1, 0, 0), far);
        var chosen = SpeakerPairing.choose(HOST, N, List.of(p(1, 0, 0)), List.of());
        var merged = SpeakerPairing.merge(HOST, N, stored, chosen, q -> !q.equals(far));
        assertEquals(far, merged.right());
        assertEquals(p(1, 0, 0), merged.left());
        // 同一个位置现在加载了、确实没有音箱 → 清掉
        assertNull(SpeakerPairing.merge(HOST, N, stored, chosen, q -> true).right());
    }

    @Test
    void unloadedStoredSpeakerYieldsToNearerLoadedOne() {
        BlockPos far = p(-2, 0, 0);
        var stored = new SpeakerPairing.Pair(null, far);
        var chosen = SpeakerPairing.choose(HOST, N, List.of(p(-1, 0, 0)), List.of());
        assertEquals(p(-1, 0, 0), SpeakerPairing.merge(HOST, N, stored, chosen, q -> !q.equals(far)).right());
        // 已存的比扫到的更近：留着
        BlockPos near = p(-1, 0, 0);
        var chosen2 = SpeakerPairing.choose(HOST, N, List.of(p(-2, 0, 0)), List.of());
        assertEquals(near, SpeakerPairing.merge(HOST, N, new SpeakerPairing.Pair(null, near), chosen2, q -> !q.equals(near)).right());
    }

    @Test
    void unloadedStoredOutOfRangeOrWrongSideIsDropped() {
        BlockPos gone = p(5, 0, 0);
        var stored = new SpeakerPairing.Pair(gone, null);
        var merged = SpeakerPairing.merge(HOST, N, stored, SpeakerPairing.Pair.EMPTY, q -> false);
        assertNull(merged.left());
    }

    @Test
    void pairContainsAndNbt() {
        var pair = new SpeakerPairing.Pair(p(1, 0, 0), null);
        assertTrue(pair.contains(p(1, 0, 0)));
        assertFalse(pair.contains(p(2, 0, 0)));
        assertEquals(Set.of(p(1, 0, 0)), Set.copyOf(pair.positions()));
    }

    @Test
    void blockEntityStoresAndSyncsPairing() {
        RecordingDeskBlockEntity be = DeviceLayoutMigrationTest.deskEntity();
        assertFalse(be.speakers().complete());
        assertTrue(be.setSpeakers(new SpeakerPairing.Pair(p(1, 0, 0), p(-1, 0, 0))));
        assertFalse(be.setSpeakers(new SpeakerPairing.Pair(p(1, 0, 0), p(-1, 0, 0))), "unchanged");
        RecordingDeskBlockEntity reloaded = DeviceLayoutMigrationTest.deskEntity();
        reloaded.loadWithComponents(be.saveWithoutMetadata(DeviceLayoutMigrationTest.REGS), DeviceLayoutMigrationTest.REGS);
        assertEquals(be.speakers(), reloaded.speakers());
        // 客户端从更新标签读：不带别的字段，也能得到配对
        CompoundTag update = be.getUpdateTag(DeviceLayoutMigrationTest.REGS);
        assertTrue(update.contains("spkL") && update.contains("spkR"));
        RecordingDeskBlockEntity client = DeviceLayoutMigrationTest.deskEntity();
        client.loadWithComponents(update, DeviceLayoutMigrationTest.REGS);
        assertEquals(be.speakers(), client.speakers());
        // 拆成一只后再同步：另一侧键不再出现
        be.setSpeakers(new SpeakerPairing.Pair(p(1, 0, 0), null));
        assertFalse(be.getUpdateTag(DeviceLayoutMigrationTest.REGS).contains("spkR"));
    }
}
