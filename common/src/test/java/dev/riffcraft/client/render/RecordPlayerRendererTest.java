package dev.riffcraft.client.render;

import dev.riffcraft.block.multi.MultiblockShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 唱机 BER 的渲染包围盒包住整套 1 × 2（四个朝向）。 */
class RecordPlayerRendererTest {
    @Test
    void renderBoxCoversTheSetForAllFacings() {
        BlockPos main = new BlockPos(10, 64, -20);
        AABB box = dev.riffcraft.block.RecordPlayerBlockEntity.renderBox(main);
        for (Direction f : Direction.Plane.HORIZONTAL) {
            for (int i = 0; i < MultiblockShape.RECORD_PLAYER.size(); i++) {
                AABB cell = new AABB(MultiblockShape.RECORD_PLAYER.cellPos(main, f, i));
                assertTrue(box.minX <= cell.minX && box.minY <= cell.minY && box.minZ <= cell.minZ
                        && box.maxX >= cell.maxX && box.maxY >= cell.maxY && box.maxZ >= cell.maxZ, f + " cell " + i);
            }
        }
    }
}
