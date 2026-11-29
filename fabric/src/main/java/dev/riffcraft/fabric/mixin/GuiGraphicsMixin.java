package dev.riffcraft.fabric.mixin;

import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.platform.ClientHooks;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 代替 NeoForge 的 RegisterItemDecorationsEvent：在原版装饰（数量、耐久条、冷却）之后给吉他画"没上弦"标记。 */
@Mixin(GuiGraphics.class)
public abstract class GuiGraphicsMixin {
    @Inject(method = "renderItemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;IILjava/lang/String;)V",
            at = @At("TAIL"))
    private void riffcraft$unstrungMark(Font font, ItemStack stack, int x, int y, @Nullable String text, CallbackInfo ci) {
        if (stack.getItem() instanceof GuitarItem) ClientHooks.decorate((GuiGraphics) (Object) this, font, stack, x, y);
    }
}
