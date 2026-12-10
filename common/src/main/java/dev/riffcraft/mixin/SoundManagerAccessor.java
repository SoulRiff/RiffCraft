package dev.riffcraft.mixin;

import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 读 SoundManager 私有的 soundEngine（看 Minecraft 的声音引擎是不是关着，见 AudioEngine.MinecraftSound）。 */
@Mixin(SoundManager.class)
public interface SoundManagerAccessor {
    @Accessor("soundEngine")
    SoundEngine riffcraft$soundEngine();
}
