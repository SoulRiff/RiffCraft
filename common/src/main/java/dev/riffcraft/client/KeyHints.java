package dev.riffcraft.client;

import net.minecraft.network.chat.Component;

/** 提示文字里的按键名：显示玩家实际绑定的键（在控制设置里改了键位，提示跟着变），不写死 K / L。 */
public final class KeyHints {
    private KeyHints() {}

    /** RiffCraft 声音设置（默认 K）。 */
    public static Component audioSettings() { return Component.keybind("key.riffcraft.audio_settings"); }

    /** 原版进度界面（默认 L）。 */
    public static Component advancements() { return Component.keybind("key.advancements"); }
}
