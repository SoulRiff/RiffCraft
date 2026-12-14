package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 多方块格子的世界坐标：局部 (右, 上, 后)，"右" = 观众的右手边 = facing 逆时针转 90°。 */
class MultiblockShapeTest {
    static final BlockPos O = BlockPos.ZERO;
    static final List<MultiblockShape> ALL = List.of(MultiblockShape.DESK, MultiblockShape.RECORD_PLAYER, MultiblockShape.BURNER);

    @Test
    void cellsForAllFacings() {
        var desk = MultiblockShape.DESK;
        assertEquals(new BlockPos(-1, 0, 0), desk.cellPos(O, Direction.NORTH, 1));
        assertEquals(new BlockPos(0, 0, -1), desk.cellPos(O, Direction.EAST, 1));
        assertEquals(new BlockPos(1, 0, 0), desk.cellPos(O, Direction.SOUTH, 1));
        assertEquals(new BlockPos(0, 0, 1), desk.cellPos(O, Direction.WEST, 1));
        assertEquals(List.of(new BlockPos(0, 0, 0), new BlockPos(-1, 0, 0), new BlockPos(0, 1, 0), new BlockPos(-1, 1, 0)),
                desk.all(O, Direction.NORTH));

        for (Direction f : Direction.Plane.HORIZONTAL) {
            assertEquals(new BlockPos(0, 1, 0), MultiblockShape.RECORD_PLAYER.cellPos(O, f, 1), f.toString());
        }
        assertEquals(List.of(new BlockPos(0, 0, 0), new BlockPos(-1, 0, 0), new BlockPos(0, 1, 0), new BlockPos(-1, 1, 0)),
                MultiblockShape.BURNER.all(O, Direction.NORTH));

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
        assertEquals(4, MultiblockShape.DESK.size());
        assertEquals(2, MultiblockShape.RECORD_PLAYER.size());
        assertEquals(4, MultiblockShape.BURNER.size());
        assertThrows(IllegalArgumentException.class, () -> MultiblockShape.of(new net.minecraft.core.Vec3i(1, 0, 0)));
    }
}
