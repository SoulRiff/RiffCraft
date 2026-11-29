package dev.riffcraft.client;

import org.lwjgl.glfw.GLFW;

/** 踩钉键的默认按键：有按键冲突上下文（NeoForge，只在演奏时生效）时用空格；没有（Fabric）时用 G，避免和跳跃冲突。 */
public final class FootswitchKey {
    private FootswitchKey() {}

    public static int defaultKey(boolean conflictContextSupported) {
        return conflictContextSupported ? GLFW.GLFW_KEY_SPACE : GLFW.GLFW_KEY_G;
    }
}
