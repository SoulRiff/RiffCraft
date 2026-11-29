package dev.riffcraft.fabric.mixin;

import dev.riffcraft.platform.ClientHooks;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 代替 NeoForge 的 MovementInputUpdateEvent：同一位置（aiStep 里 input.tick 之后）锁定演奏中的移动。 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
    @Shadow public Input input;

    @Inject(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/Input;tick(ZF)V", shift = At.Shift.AFTER))
    private void riffcraft$lockMovement(CallbackInfo ci) {
        ClientHooks.onMovementInput(input, (LocalPlayer) (Object) this);
    }
}
