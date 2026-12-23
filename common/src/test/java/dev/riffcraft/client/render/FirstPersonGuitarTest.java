package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** 第一人称手部视角：竖直视场固定 70°，屏幕 y 从 -1（底）到 1（顶）。 */
class FirstPersonGuitarTest {
    /** 吉他模型里的一点 → 屏幕（x 以半屏高为单位，y 为 -1..1）。 */
    private static Vector3f screen(float blend, float mx, float my, float mz) {
        PoseStack pose = new PoseStack();
        GuitarArmPoses.placeGuitar(pose, blend, 0f);
        Vector3f p = pose.last().pose().transformPosition(
                new Vector3f(mx / 16 - 0.5f, my / 16 - 0.5f, mz / 16 - 0.5f).mul(0.85f));
        float f = (float) (1 / Math.tan(Math.toRadians(35)));
        return new Vector3f(f * p.x / -p.z, f * p.y / -p.z, p.z);
    }

    @ParameterizedTest @ValueSource(floats = {0f, 0.5f, 1f})
    void wholeNeckStaysOnScreenBelowTheCrosshair(float blend) {
        for (float y = 16; y <= 30; y++) {   // 琴身接合处 → 最长的琴头
            Vector3f p = screen(blend, 8, y, 9.4f);
            assertTrue(p.y > -1f, "琴颈掉出屏幕底边: 模型 y=" + y + " 屏幕 " + p);
            assertTrue(p.y < -0.05f, "挡住准星: 模型 y=" + y + " 屏幕 " + p);
            assertTrue(p.x > -4f / 3, "4:3 屏幕上也看得见琴头: " + p);
        }
    }

    @ParameterizedTest @ValueSource(floats = {0f, 0.5f, 1f})
    void nothingPokesThroughTheCamera(float blend) {
        for (float x : new float[]{1.75f, 14.25f}) for (float y : new float[]{0, 30.25f}) for (float z : new float[]{6.2f, 10.25f}) {
            assertTrue(screen(blend, x, y, z).z < -0.1f);
        }
    }

    @Test void neckRisesToTheUpperLeftAndPlayingIsHigher() {
        Vector3f joint = screen(1, 8, 16, 9.4f), head = screen(1, 8, 27, 9.4f);
        assertTrue(head.x < joint.x && head.y > joint.y);
        assertTrue(screen(1, 8, 10, 9.4f).y > screen(0, 8, 10, 9.4f).y);
    }
}
