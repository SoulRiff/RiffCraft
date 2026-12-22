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
    static final List<MultiblockShape> ALL = List.of(MultiblockShape.DESK, MultiblockShape.RECORD_PLAYER, MultiblockShape.BURNER,
            MultiblockShape.LEGACY_DESK, MultiblockShape.LEGACY_RECORD_PLAYER, MultiblockShape.LEGACY_BURNER);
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
        // 刻录机右边那格被炸掉：主格查一次 → 整体拆掉（主格按战利品表掉 1 个）
        var pair = new FakeCells().fill(MultiblockShape.BURNER, M, f);
        pair.present.remove(MultiblockShape.BURNER.cellPos(M, f, 1));
        assertEquals(Sibling.CHECK_MAIN, MultiblockRules.siblingChanged(pair, MultiblockShape.BURNER, M, f, 0));
        assertEquals(MainCheck.DESTROY, MultiblockRules.mainCheck(pair, MultiblockShape.BURNER, M, f));

        // 老形状（2×2）的刻录机右上格没了：其余非主格等主格处理，主格查一次
        var s = MultiblockShape.LEGACY_BURNER;
        var burner = new FakeCells().fill(s, M, f);
        burner.present.remove(s.cellPos(M, f, 3));
        assertEquals(Sibling.KEEP, MultiblockRules.siblingChanged(burner, s, s.cellPos(M, f, 1), f, 1));
        assertEquals(Sibling.KEEP, MultiblockRules.siblingChanged(burner, s, s.cellPos(M, f, 2), f, 2));
        assertEquals(Sibling.CHECK_MAIN, MultiblockRules.siblingChanged(burner, s, M, f, 0));
        assertEquals(MainCheck.DESTROY, MultiblockRules.mainCheck(burner, s, M, f));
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
        assertEquals(MainCheck.OK, MultiblockRules.mainCheck(whole, s, M, f));
    }

    @Test
    void diagonalLossChecksMainOnlyWhenLoaded() {
        var s = MultiblockShape.LEGACY_BURNER;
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
        var s = MultiblockShape.LEGACY_DESK;
        var w = new FakeCells().fill(s, M, Direction.NORTH);
        w.present.put(s.cellPos(M, Direction.NORTH, 1), new FakeCells.Cell(Direction.SOUTH, 1));
        assertEquals(Sibling.CHECK_MAIN, MultiblockRules.siblingChanged(w, s, M, Direction.NORTH, 0));
        assertEquals(MainCheck.DESTROY, MultiblockRules.mainCheck(w, s, M, Direction.NORTH));
        // 格号不对也算不在
        var w2 = new FakeCells().fill(s, M, Direction.NORTH);
        w2.present.put(s.cellPos(M, Direction.NORTH, 2), new FakeCells.Cell(Direction.NORTH, 3));
        assertEquals(MainCheck.DESTROY, MultiblockRules.mainCheck(w2, s, M, Direction.NORTH));
    }

    @Test
    void staleCellsPerDevice() {
        assertEquals(List.of(1, 2, 3), MultiblockRules.staleCells(MultiblockShape.LEGACY_DESK, MultiblockShape.DESK));
        assertEquals(List.of(1), MultiblockRules.staleCells(MultiblockShape.LEGACY_RECORD_PLAYER, MultiblockShape.RECORD_PLAYER));
        assertEquals(List.of(2, 3), MultiblockRules.staleCells(MultiblockShape.LEGACY_BURNER, MultiblockShape.BURNER));
        // 形状没变的：没有老格子
        assertEquals(List.of(), MultiblockRules.staleCells(MultiblockShape.BURNER, MultiblockShape.BURNER));
    }

    @Test
    void trimLegacyClearsOnlyOwnCells() {
        var legacy = MultiblockShape.LEGACY_DESK;
        for (Direction f : Direction.Plane.HORIZONTAL) {
            var w = new FakeCells().fill(legacy, M, f);
            List<BlockPos> cleared = new java.util.ArrayList<>();
            assertEquals(3, MultiblockRules.trimLegacy(w, legacy, MultiblockShape.DESK, M, f, cleared::add), f.toString());
            assertEquals(List.of(legacy.cellPos(M, f, 1), legacy.cellPos(M, f, 2), legacy.cellPos(M, f, 3)), cleared, "main is never cleared");
            // 其中一格被别的方块占着（不是本套的格子）：不碰它
            var w2 = new FakeCells().fill(legacy, M, f);
            w2.present.remove(legacy.cellPos(M, f, 2));
            w2.occupied.add(legacy.cellPos(M, f, 2));
            cleared.clear();
            assertEquals(2, MultiblockRules.trimLegacy(w2, legacy, MultiblockShape.DESK, M, f, cleared::add), f.toString());
            assertFalse(cleared.contains(legacy.cellPos(M, f, 2)));
            // 朝向不同的邻居格不算本套的
            var w3 = new FakeCells().fill(legacy, M, f);
            w3.present.put(legacy.cellPos(M, f, 1), new FakeCells.Cell(f.getOpposite(), 1));
            assertEquals(2, MultiblockRules.trimLegacy(w3, legacy, MultiblockShape.DESK, M, f, p -> {}), f.toString());
            // 没加载的格子不碰（isCell 对没加载的格子说"在"，但清它会同步载入区块）
            var w4 = new FakeCells().fill(legacy, M, f);
            w4.unloaded.add(legacy.cellPos(M, f, 3));
            assertEquals(2, MultiblockRules.trimLegacy(w4, legacy, MultiblockShape.DESK, M, f, p -> {}), f.toString());
            assertFalse(MultiblockRules.staleCellsLoaded(w4, legacy, MultiblockShape.DESK, M, f));
            assertTrue(MultiblockRules.staleCellsLoaded(w, legacy, MultiblockShape.DESK, M, f));
        }
    }

    @Test
    void staleCellRemovesSelf() {
        // 改版前的老格子（格号超出新形状）在迁移前收到邻居更新：直接变空气，不查主格、不越界
        for (var s : List.of(MultiblockShape.DESK, MultiblockShape.RECORD_PLAYER, MultiblockShape.BURNER)) {
            for (Direction f : Direction.Plane.HORIZONTAL) {
                for (int i = s.size(); i < 4; i++) {
                    int idx = i;
                    assertEquals(Sibling.REMOVE_SELF, assertDoesNotThrow(
                            () -> MultiblockRules.siblingChanged(new FakeCells(), s, M, f, idx)), s + " " + f + " " + i);
                }
            }
        }
    }

    @Test
    void unloadedNeighbourCountsAsPresent() {
        // 多格设备跨区块边界：邻格的区块还没加载时不能把整套拆掉（F14）；用 2×2 的老形状把四个方向的格子都摆出来
        var s = MultiblockShape.LEGACY_DESK;
        Direction f = Direction.NORTH;
        var w = new FakeCells().fill(s, M, f);
        for (int i : new int[]{1, 3}) {
            w.present.remove(s.cellPos(M, f, i));
            w.unloaded.add(s.cellPos(M, f, i));
        }
        assertEquals(Sibling.KEEP, MultiblockRules.siblingChanged(w, s, M, f, 0));
        assertEquals(MainCheck.OK, MultiblockRules.mainCheck(w, s, M, f));
        // 没加载的格子也不能拿来放东西
        var empty = new FakeCells();
        empty.unloaded.add(s.cellPos(M, f, 2));
        assertFalse(MultiblockRules.canPlace(empty, s, M, f));
    }
}
