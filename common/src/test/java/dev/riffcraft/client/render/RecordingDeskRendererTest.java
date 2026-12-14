package dev.riffcraft.client.render;

import com.mojang.math.Axis;
import dev.riffcraft.block.multi.MultiblockShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 录音台 BER 的摆放：朝向旋转和 blockstate 一致；渲染包围盒包住整套 2 × 2（四个朝向）。 */
class RecordingDeskRendererTest {
    @Test
    void yRotMatchesBlockstate() {
        // blockstate 的 y 旋转（tools/preview_sets._rot_y）：每 90° 把朝北坐标 (x, z) 变成 (16 − z, x)，绕格子中心顺时针
        int[] stateY = {0, 90, 180, 270};
        Direction[] facing = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        float[][] pts = {{1, 3, 2}, {-7.5f, 15, 4.5f}, {16, 0, 16}};
        for (int k = 0; k < 4; k++) {
            Matrix4f m = new Matrix4f().translate(0.5f, 0, 0.5f)
                    .rotate(Axis.YP.rotationDegrees(RecordingDeskRenderer.yRot(facing[k]))).translate(-0.5f, 0, -0.5f);
            for (float[] p : pts) {
                float x = p[0], z = p[2];
                for (int r = 0; r < stateY[k] / 90; r++) {
                    float nx = 16 - z;
                    z = x;
                    x = nx;
                }
                Vector3f got = m.transformPosition(new Vector3f(p[0] / 16, p[1] / 16, p[2] / 16));
                assertEquals(x / 16, got.x, 1e-5, facing[k] + " x");
                assertEquals(p[1] / 16, got.y, 1e-5);
                assertEquals(z / 16, got.z, 1e-5, facing[k] + " z");
            }
        }
    }

    @Test
    void renderBoxCoversTheSetForAllFacings() {
        BlockPos main = new BlockPos(10, 64, -20);
        AABB box = RecordingDeskRenderer.renderBox(main);
        for (Direction f : Direction.Plane.HORIZONTAL) {
            for (int i = 0; i < MultiblockShape.DESK.size(); i++) {
                AABB cell = new AABB(MultiblockShape.DESK.cellPos(main, f, i));
                assertTrue(box.minX <= cell.minX && box.minY <= cell.minY && box.minZ <= cell.minZ
                        && box.maxX >= cell.maxX && box.maxY >= cell.maxY && box.maxZ >= cell.maxZ, f + " cell " + i);
            }
        }
    }
}
