package dev.riffcraft.fabric.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.riffcraft.client.render.GuitarArmPoses;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.PickItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 代替 NeoForge 的 IClientItemExtensions.applyForgeHandTransform：吉他 / 拨片的第一人称变换。
 * NeoForge 在 renderArmWithItem 的"普通物品"分支里，扩展返回 true 时跳过原版的使用动画/挥手/applyItemArmTransform，
 * 然后照常 renderItem。这里在方法开头对本模组的两类物品做同样的事：自己 push → 变换 → renderItem → pop，并取消原版。
 * 扩展返回 false（拨片但没在弹）时什么都不改，交回原版。
 */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererMixin {
    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void riffcraft$guitarHandTransform(AbstractClientPlayer player, float partialTicks, float pitch, InteractionHand hand,
                                               float swingProgress, ItemStack stack, float equippedProgress, PoseStack pose,
                                               MultiBufferSource buffer, int light, CallbackInfo ci) {
        if (GuitarArmPoses.hidesEmptyHand(player, hand, stack)) {
            ci.cancel();
            return;
        }
        boolean guitar = stack.getItem() instanceof GuitarItem;
        if (!(guitar || stack.getItem() instanceof PickItem) || player.isScoping()) return;
        var local = Minecraft.getInstance().player;
        if (local == null) return;
        HumanoidArm arm = hand == InteractionHand.MAIN_HAND ? player.getMainArm() : player.getMainArm().getOpposite();
        pose.pushPose();
        boolean handled = guitar
                ? GuitarArmPoses.firstPersonGuitar(pose, local, arm, stack, equippedProgress)
                : GuitarArmPoses.firstPersonPick(pose, local, arm, stack);
        if (handled) {
            boolean right = arm == HumanoidArm.RIGHT;
            ((ItemInHandRenderer) (Object) this).renderItem(player, stack,
                    right ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND : ItemDisplayContext.FIRST_PERSON_LEFT_HAND,
                    !right, pose, buffer, light);
        }
        pose.popPose();
        if (handled) ci.cancel();
    }
}
