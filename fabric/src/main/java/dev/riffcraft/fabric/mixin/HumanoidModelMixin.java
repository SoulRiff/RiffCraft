package dev.riffcraft.fabric.mixin;

import dev.riffcraft.client.render.GuitarArmPoses;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.PickItem;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 代替 NeoForge 的 ArmPose 枚举扩展。NeoForge 补丁版 HumanoidModel 在 poseRightArm/poseLeftArm 的 switch default 分支
 * 调 ArmPose.applyTransform 后直接 return（javap 已核对），即"该手臂的姿势"这一步。这里在同两个方法的尾部套用
 * GuitarArmPoses，于是 setupAnim 之后的潜行 xRot += 0.4、攻击挥手、bobArms 照样叠加在上面，与 NeoForge 一致。
 */
@Mixin(HumanoidModel.class)
public abstract class HumanoidModelMixin<T extends LivingEntity> {
    @Shadow @Final public ModelPart rightArm;
    @Shadow @Final public ModelPart leftArm;

    @Inject(method = "poseRightArm(Lnet/minecraft/world/entity/LivingEntity;)V", at = @At("TAIL"))
    private void riffcraft$poseRight(T entity, CallbackInfo ci) {
        riffcraft$apply(entity, HumanoidArm.RIGHT, rightArm);
    }

    @Inject(method = "poseLeftArm(Lnet/minecraft/world/entity/LivingEntity;)V", at = @At("TAIL"))
    private void riffcraft$poseLeft(T entity, CallbackInfo ci) {
        riffcraft$apply(entity, HumanoidArm.LEFT, leftArm);
    }

    private static void riffcraft$apply(LivingEntity entity, HumanoidArm arm, ModelPart part) {
        InteractionHand hand = entity.getMainArm() == arm ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        // NeoForge 只在该手拿着吉他 / 拨片时才问对应物品的 getArmPose
        if (hand == InteractionHand.OFF_HAND) {
            if (entity.getOffhandItem().getItem() instanceof GuitarItem && GuitarArmPoses.wantsFret(entity, hand)) {
                GuitarArmPoses.applyFret(part, entity, arm);
            }
        } else if (entity.getMainHandItem().getItem() instanceof PickItem && GuitarArmPoses.wantsStrum(entity, hand)) {
            GuitarArmPoses.applyStrum(part, entity, arm);
        }
    }
}
