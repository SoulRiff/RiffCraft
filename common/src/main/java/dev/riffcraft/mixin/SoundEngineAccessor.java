package dev.riffcraft.mixin;

import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 读 SoundEngine 私有的 loaded：启动失败（"Turning off sounds &amp; music"）后一直是 false。 */
@Mixin(SoundEngine.class)
public interface SoundEngineAccessor {
    @Accessor("loaded")
    boolean riffcraft$loaded();
}
