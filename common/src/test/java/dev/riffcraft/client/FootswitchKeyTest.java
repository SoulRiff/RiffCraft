package dev.riffcraft.client;

import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** 踩钉默认键：没有按键冲突上下文的加载器（Fabric）不能默认绑空格，否则和跳跃冲突。 */
class FootswitchKeyTest {
    @Test
    void withoutConflictContextDefaultIsNotJump() {
        assertNotEquals(GLFW.GLFW_KEY_SPACE, FootswitchKey.defaultKey(false));
        assertEquals(GLFW.GLFW_KEY_G, FootswitchKey.defaultKey(false));
    }

    @Test
    void withConflictContextDefaultStaysSpace() {
        assertEquals(GLFW.GLFW_KEY_SPACE, FootswitchKey.defaultKey(true));
    }
}
