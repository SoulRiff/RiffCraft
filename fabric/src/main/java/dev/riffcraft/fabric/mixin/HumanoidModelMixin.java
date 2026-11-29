package dev.riffcraft.fabric.mixin;

import dev.riffcraft.client.render.GuitarArmPoses;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.PickItem;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 代替 NeoForge 的 ArmPose 枚举扩展：原版摆完手臂后（setupAnim 尾部），副手吉他 → FRET，主手拨片 → STRUM。
 * PlayerModel 在 super.setupAnim 之后才把袖子 copyFrom 手臂，所以袖子会跟着动。
 */
@Mixin(HumanoidModel.class)
public abstract class HumanoidModelMixin<T extends LivingEntity> {
    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void riffcraft$guitarPoses(T entity, float limbSwing, float limbSwingAmount, float ageInTicks,
                                       float netHeadYaw, float headPitch, CallbackInfo ci) {
        HumanoidModel<?> model = (HumanoidModel<?>) (Object) this;
        HumanoidArm main = entity.getMainArm();
        HumanoidArm off = main.getOpposite();
        // NeoForge 只在该手拿着吉他 / 拨片时才问对应物品的 getArmPose
        if (entity.getOffhandItem().getItem() instanceof GuitarItem && GuitarArmPoses.wantsFret(entity, InteractionHand.OFF_HAND)) {
            GuitarArmPoses.applyFret(off == HumanoidArm.LEFT ? model.leftArm : model.rightArm, entity, off);
        }
        if (entity.getMainHandItem().getItem() instanceof PickItem && GuitarArmPoses.wantsStrum(entity, InteractionHand.MAIN_HAND)) {
            GuitarArmPoses.applyStrum(main == HumanoidArm.LEFT ? model.leftArm : model.rightArm, entity, main);
        }
    }
}
