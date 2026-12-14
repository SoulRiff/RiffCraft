package dev.riffcraft.block.multi;

import dev.riffcraft.block.multi.MultiblockRules.MainCheck;
import dev.riffcraft.block.multi.MultiblockRules.Sibling;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 多方块的放置、拆除、缺格处理规则（纯逻辑，用假世界）。 */
class MultiblockRulesTest {
    static final List<MultiblockShape> ALL = List.of(MultiblockShape.DESK, MultiblockShape.RECORD_PLAYER, MultiblockShape.BURNER);
    static final BlockPos M = new BlockPos(3, 64, 7);

    /** 假世界：present 里是本套方块的格子（朝向 + 格号），occupied 是别的方块，unloaded 是没加载的区块。 */
    static final class FakeCells implements Cells {
        record Cell(Direction facing, int index) {}

        final Map<BlockPos, Cell> present = new HashMap<>();
        final Set<BlockPos> occupied = new HashSet<>();
        final Set<BlockPos> unloaded = new HashSet<>();

        FakeCells fill(MultiblockShape s, BlockPos main, Direction f) {
            for (int i = 0; i < s.size(); i++) present.put(s.cellPos(main, f, i), new Cell(f, i));
            return this;
        }

        @Override public boolean replaceable(BlockPos p) {
            return !unloaded.contains(p) && !present.containsKey(p) && !occupied.contains(p);
        }

        @Override public boolean loaded(BlockPos p) { return !unloaded.contains(p); }

        @Override public boolean isCell(BlockPos p, Direction facing, int i) {
            if (unloaded.contains(p)) return true;
            Cell c = present.get(p);
            return c != null && c.facing() == facing && c.index() == i;
        }
    }

    @Test
    void placementBlockedWhenAnyCellOccupied() {
        for (var s : ALL) {
            for (Direction f : Direction.Plane.HORIZONTAL) {
                assertTrue(MultiblockRules.canPlace(new FakeCells(), s, M, f), s + " " + f);
                for (int i = 0; i < s.size(); i++) {
                    var w = new FakeCells();
                    w.occupied.add(s.cellPos(M, f, i));
                    assertFalse(MultiblockRules.canPlace(w, s, M, f), s + " " + f + " cell " + i);
                }
            }
        }
    }

    @Test
    void breakingAnyPartRemovesWholeAndDropsOne() {
        for (var s : ALL) {
            for (Direction f : Direction.Plane.HORIZONTAL) {
                for (int i = 0; i < s.size(); i++) {
                    BlockPos broken = s.cellPos(M, f, i);
                    var plan = MultiblockRules.playerBreak(s, broken, f, i, false);
                    int drops = (i == 0 ? 1 : 0) + (plan.dropFrom() != null ? 1 : 0);
                    assertEquals(1, drops, s + " " + f + " " + i);
                    if (plan.dropFrom() != null) assertEquals(M, plan.dropFrom());
                    assertWhole(s, f, broken, plan);
                }
            }
        }
    }

    @Test
    void creativeBreakDropsNothing() {
        for (var s : ALL) {
            for (Direction f : Direction.Plane.HORIZONTAL) {
                for (int i = 0; i < s.size(); i++) {
                    BlockPos broken = s.cellPos(M, f, i);
                    var plan = MultiblockRules.playerBreak(s, broken, f, i, true);
                    assertNull(plan.dropFrom(), s + " " + f + " " + i);   // 创造模式原版本身也不掉主格
                    assertWhole(s, f, broken, plan);
                }
            }
        }
    }

    private static void assertWhole(MultiblockShape s, Direction f, BlockPos broken, MultiblockRules.BreakPlan plan) {
        assertFalse(plan.removeSilently().contains(broken));
        Set<BlockPos> all = new HashSet<>(plan.removeSilently());
        all.add(broken);
        assertEquals(new HashSet<>(s.all(M, f)), all);
        assertEquals(s.size() - 1, plan.removeSilently().size());
    }

    @Test
    void nonPlayerLossDropsExactlyOnce() {
        Direction f = Direction.EAST;
        // 唱机上半格被炸掉：主格查一次 → 整体拆掉（主格按战利品表掉 1 个）
        var player = new FakeCells().fill(MultiblockShape.RECORD_PLAYER, M, f);
        player.present.remove(MultiblockShape.RECORD_PLAYER.cellPos(M, f, 1));
        assertEquals(Sibling.CHECK_MAIN, MultiblockRules.siblingChanged(player, MultiblockShape.RECORD_PLAYER, M, f, 0));
        assertEquals(MainCheck.DESTROY, MultiblockRules.mainCheck(player, MultiblockShape.RECORD_PLAYER, M, f, false));

        // 刻录机右上格没了：其余非主格等主格处理，主格查一次
        var s = MultiblockShape.BURNER;
        var burner = new FakeCells().fill(s, M, f);
        burner.present.remove(s.cellPos(M, f, 3));
        assertEquals(Sibling.KEEP, MultiblockRules.siblingChanged(burner, s, s.cellPos(M, f, 1), f, 1));
        assertEquals(Sibling.KEEP, MultiblockRules.siblingChanged(burner, s, s.cellPos(M, f, 2), f, 2));
        assertEquals(Sibling.CHECK_MAIN, MultiblockRules.siblingChanged(burner, s, M, f, 0));
        assertEquals(MainCheck.DESTROY, MultiblockRules.mainCheck(burner, s, M, f, false));
        // 右上格和主格不相邻（对角）：相邻的非主格看到兄弟格变化时要替主格排检查
        assertTrue(MultiblockRules.isSibling(s, s.cellPos(M, f, 1), f, 1, s.cellPos(M, f, 3)));
        assertFalse(MultiblockRules.isSibling(s, s.cellPos(M, f, 1), f, 1, s.cellPos(M, f, 1)));
        assertFalse(MultiblockRules.isSibling(s, s.cellPos(M, f, 1), f, 1, M.below()));

        // 主格没了（已按战利品表掉落）：每个非主格自己变空气
        var gone = new FakeCells().fill(s, M, f);
        gone.present.remove(M);
        for (int i = 1; i < s.size(); i++) {
            assertEquals(Sibling.REMOVE_SELF, MultiblockRules.siblingChanged(gone, s, s.cellPos(M, f, i), f, i), "cell " + i);
        }
        // 完整时什么都不做
        var whole = new FakeCells().fill(s, M, f);
        for (int i = 0; i < s.size(); i++) {
            assertEquals(Sibling.KEEP, MultiblockRules.siblingChanged(whole, s, s.cellPos(M, f, i), f, i));
        }
        assertEquals(MainCheck.OK, MultiblockRules.mainCheck(whole, s, M, f, false));
    }

    @Test
    void diagonalLossChecksMainOnlyWhenLoaded() {
        var s = MultiblockShape.BURNER;
        Direction f = Direction.SOUTH;
        BlockPos c1 = s.cellPos(M, f, 1), c3 = s.cellPos(M, f, 3);
        var w = new FakeCells().fill(s, M, f);
        w.present.remove(c3);
        // 对角格没了：相邻的非主格替主格排检查
        assertEquals(java.util.Optional.of(M), MultiblockRules.mainCheckFor(w, s, c1, f, 1, c3));
        // 不是兄弟格的邻居变化、主格自己：不排
        assertEquals(java.util.Optional.empty(), MultiblockRules.mainCheckFor(w, s, c1, f, 1, c1.below()));
        assertEquals(java.util.Optional.empty(), MultiblockRules.mainCheckFor(w, s, M, f, 0, c1));
        // 主格所在区块没加载：不往没加载的位置排 tick（原版会报错并丢掉）
        w.unloaded.add(M);
        assertEquals(java.util.Optional.empty(), MultiblockRules.mainCheckFor(w, s, c1, f, 1, c3));
    }

    @Test
    void wrongFacingCountsAsMissing() {
        var s = MultiblockShape.DESK;
        var w = new FakeCells().fill(s, M, Direction.NORTH);
        w.present.put(s.cellPos(M, Direction.NORTH, 1), new FakeCells.Cell(Direction.SOUTH, 1));
        assertEquals(Sibling.CHECK_MAIN, MultiblockRules.siblingChanged(w, s, M, Direction.NORTH, 0));
        assertEquals(MainCheck.DESTROY, MultiblockRules.mainCheck(w, s, M, Direction.NORTH, false));
        // 格号不对也算不在
        var w2 = new FakeCells().fill(s, M, Direction.NORTH);
        w2.present.put(s.cellPos(M, Direction.NORTH, 2), new FakeCells.Cell(Direction.NORTH, 3));
        assertEquals(MainCheck.DESTROY, MultiblockRules.mainCheck(w2, s, M, Direction.NORTH, false));
    }

    @Test
    void legacyFillOrKeepLone() {
        var s = MultiblockShape.DESK;
        Direction f = Direction.WEST;
        var lone = new FakeCells();
        lone.present.put(M, new FakeCells.Cell(f, 0));
        assertEquals(MainCheck.FILL, MultiblockRules.mainCheck(lone, s, M, f, true));
        lone.occupied.add(s.cellPos(M, f, 3));
        assertEquals(MainCheck.KEEP_LONE, MultiblockRules.mainCheck(lone, s, M, f, true));
        // 完整的旧录音台：什么都不用补
        assertEquals(MainCheck.OK, MultiblockRules.mainCheck(new FakeCells().fill(s, M, f), s, M, f, true));
    }

    @Test
    void unloadedNeighbourCountsAsPresent() {
        // 2×2 跨区块边界：邻格的区块还没加载时不能把整套拆掉（F14）
        var s = MultiblockShape.DESK;
        Direction f = Direction.NORTH;
        var w = new FakeCells().fill(s, M, f);
        for (int i : new int[]{1, 3}) {
            w.present.remove(s.cellPos(M, f, i));
            w.unloaded.add(s.cellPos(M, f, i));
        }
        assertEquals(Sibling.KEEP, MultiblockRules.siblingChanged(w, s, M, f, 0));
        assertEquals(MainCheck.OK, MultiblockRules.mainCheck(w, s, M, f, false));
        // 没加载的格子也不能拿来放东西
        var empty = new FakeCells();
        empty.unloaded.add(s.cellPos(M, f, 2));
        assertFalse(MultiblockRules.canPlace(empty, s, M, f));
    }
}
