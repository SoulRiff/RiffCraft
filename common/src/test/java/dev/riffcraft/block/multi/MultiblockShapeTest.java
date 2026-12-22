package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 多方块格子的世界坐标：局部 (右, 上, 后)，"右" = 观众的右手边 = facing 逆时针转 90°。 */
class MultiblockShapeTest {
    static final BlockPos O = BlockPos.ZERO;
    static final List<MultiblockShape> ALL = List.of(MultiblockShape.DESK, MultiblockShape.RECORD_PLAYER, MultiblockShape.BURNER,
            MultiblockShape.LEGACY_DESK, MultiblockShape.LEGACY_RECORD_PLAYER, MultiblockShape.LEGACY_BURNER);

    @Test
    void cellsForAllFacings() {
        var burner = MultiblockShape.BURNER;
        assertEquals(new BlockPos(-1, 0, 0), burner.cellPos(O, Direction.NORTH, 1));
        assertEquals(new BlockPos(0, 0, -1), burner.cellPos(O, Direction.EAST, 1));
        assertEquals(new BlockPos(1, 0, 0), burner.cellPos(O, Direction.SOUTH, 1));
        assertEquals(new BlockPos(0, 0, 1), burner.cellPos(O, Direction.WEST, 1));
        assertEquals(List.of(new BlockPos(0, 0, 0), new BlockPos(-1, 0, 0)), burner.all(O, Direction.NORTH));
        assertEquals(List.of(O), MultiblockShape.DESK.all(O, Direction.NORTH));
        assertEquals(List.of(O), MultiblockShape.RECORD_PLAYER.all(O, Direction.SOUTH));

        // 改版前的老形状（迁移用）
        var desk = MultiblockShape.LEGACY_DESK;
        assertEquals(List.of(new BlockPos(0, 0, 0), new BlockPos(-1, 0, 0), new BlockPos(0, 1, 0), new BlockPos(-1, 1, 0)),
                desk.all(O, Direction.NORTH));
        for (Direction f : Direction.Plane.HORIZONTAL) {
            assertEquals(new BlockPos(0, 1, 0), MultiblockShape.LEGACY_RECORD_PLAYER.cellPos(O, f, 1), f.toString());
        }
        assertEquals(List.of(new BlockPos(0, 0, 0), new BlockPos(-1, 0, 0), new BlockPos(0, 1, 0), new BlockPos(-1, 1, 0)),
                MultiblockShape.LEGACY_BURNER.all(O, Direction.NORTH));

        BlockPos m = new BlockPos(12, 70, -40);
        for (var s : ALL) {
            for (Direction f : Direction.Plane.HORIZONTAL) {
                for (int i = 0; i < s.size(); i++) {
                    assertEquals(m, s.mainOf(s.cellPos(m, f, i), f, i), s + " " + f + " " + i);
                }
                assertEquals(m, s.cellPos(m, f, 0));
            }
        }
    }

    @Test
    void sizesAndMainCellFirst() {
        assertEquals(1, MultiblockShape.DESK.size());
        assertEquals(1, MultiblockShape.RECORD_PLAYER.size());
        assertEquals(2, MultiblockShape.BURNER.size());
        assertEquals(4, MultiblockShape.LEGACY_DESK.size());
        assertEquals(2, MultiblockShape.LEGACY_RECORD_PLAYER.size());
        assertEquals(4, MultiblockShape.LEGACY_BURNER.size());
        assertThrows(IllegalArgumentException.class, () -> MultiblockShape.of(new net.minecraft.core.Vec3i(1, 0, 0)));
    }
}
