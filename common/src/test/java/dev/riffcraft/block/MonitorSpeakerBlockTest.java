package dev.riffcraft.block;

import dev.riffcraft.testsupport.TestBlocks;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 监听音箱：普通单格方块，只有 facing 与 paired 两个属性。 */
class MonitorSpeakerBlockTest {
    static MonitorSpeakerBlock block;

    static synchronized MonitorSpeakerBlock block() {
        if (block == null) block = TestBlocks.block(() -> new MonitorSpeakerBlock(BlockBehaviour.Properties.of()));
        return block;
    }

    @Test
    void defaultIsUnpaired() {
        BlockState s = block().defaultBlockState();
        assertFalse(s.getValue(MonitorSpeakerBlock.PAIRED));
        assertEquals(Direction.NORTH, s.getValue(MonitorSpeakerBlock.FACING));
    }

    @Test
    void shapeRotatesWithFacing() {
        AABB n = MonitorSpeakerBlock.shapeFor(Direction.NORTH).bounds();
        AABB e = MonitorSpeakerBlock.shapeFor(Direction.EAST).bounds();
        assertEquals(10 / 16.0, n.maxY, 1e-9);
        assertEquals(10 / 16.0, e.maxY, 1e-9);
        // 朝北：x 5–11.5、z 4–12；朝东是它转 90°：x 4–12、z 5–11.5
        assertEquals(5 / 16.0, n.minX, 1e-9);
        assertEquals(11.5 / 16.0, n.maxX, 1e-9);
        assertEquals(4 / 16.0, n.minZ, 1e-9);
        assertEquals(12 / 16.0, n.maxZ, 1e-9);
        assertEquals(4 / 16.0, e.minX, 1e-9);
        assertEquals(12 / 16.0, e.maxX, 1e-9);
        assertEquals(5 / 16.0, e.minZ, 1e-9);
        assertEquals(11.5 / 16.0, e.maxZ, 1e-9);
    }
}
