package dev.riffcraft.client.render;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Direction;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CulledItemModelTest {
    /** z = 1 平面上朝 +Z（南）的单位正方形，顶点顺序和原版烘焙一样：从正面看逆时针。 */
    private static CulledItemModel.Mesh south() {
        float[] v = {0, 1, 1, 0, 0,  0, 0, 1, 0, 1,  1, 0, 1, 1, 1,  1, 1, 1, 1, 0};
        return CulledItemModel.mesh(v, new Direction[]{Direction.SOUTH}, new int[]{-1});
    }

    @Test void drawsOnlyFacesTowardsTheEye() {
        var m = south();
        assertTrue(m.faces(0, 0.5f, 0.5f, 3f));
        assertFalse(m.faces(0, 0.5f, 0.5f, -3f));
        assertFalse(m.faces(0, 0.5f, 0.5f, 0.5f), "眼睛在面的背后一侧");
        assertTrue(m.faces(0, 9f, 0.5f, 1f), "正好侧对着的面照画");
    }

    @Test void keepsPositionsUvAndTintOfBakedQuads() {
        int[] raw = new int[32];
        for (int c = 0; c < 4; c++) {
            raw[c * 8] = Float.floatToRawIntBits(c);
            raw[c * 8 + 4] = Float.floatToRawIntBits(0.25f);
            raw[c * 8 + 5] = Float.floatToRawIntBits(0.75f);
        }
        var m = CulledItemModel.bake(List.of(new BakedQuad(raw, 0, Direction.UP, null, true), new BakedQuad(raw, -1, Direction.UP, null, true)));
        assertArrayEquals(new int[]{0, -1}, m.tint(), "背带面的染色编号要带过来");
        assertEquals(3f, m.vertices()[15]);
        assertEquals(0.25f, m.vertices()[3]);
        assertEquals(0.75f, m.vertices()[4]);
    }

    @Test void boundingSphereCoversEveryVertex() {
        var m = south();
        assertEquals(Math.sqrt(2) / 2, m.radius(), 1e-5);
        assertEquals(0.5f, m.cx(), 1e-6f);
        assertEquals(1f, m.cz(), 1e-6f);
    }

    @Test void findsTheEyeThroughBobViewAndModelTransforms() {
        // 视图把世界平移 -(3, 4, 5) 再旋转；模型缩放 0.9、放在 (1, 0, 2)
        Matrix4f clip = new Matrix4f().perspective(1.2f, 16f / 9, 0.05f, 100f)
                .rotateX(0.3f).rotateY(1.1f).translate(-3, -4, -5).translate(1, 0, 2).scale(0.9f);
        Vector3f eye = new Vector3f();
        assertTrue(CulledItemModel.eye(clip, eye));
        assertEquals((3 - 1) / 0.9f, eye.x, 1e-2f);
        assertEquals(4 / 0.9f, eye.y, 1e-2f);
        assertEquals((5 - 2) / 0.9f, eye.z, 1e-2f);
    }

    @Test void orthographicProjectionHasNoEye() {
        assertFalse(CulledItemModel.isPerspective(new Matrix4f().ortho(-1, 1, -1, 1, 0, 10)));
        assertTrue(CulledItemModel.isPerspective(new Matrix4f().perspective(1f, 1f, 0.05f, 100f).translate(0.1f, 0.05f, 0)));
    }
}
