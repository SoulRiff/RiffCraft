package dev.riffcraft.platform.neoforge.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.riffcraft.client.render.GuitarArmPoses;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.common.asm.enumextension.EnumProxy;
import net.neoforged.neoforge.client.IArmPoseTransformer;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

/**
 * NeoForge 侧的 ArmPose 枚举扩展（META-INF/enumextensions.json 引用本类的 *_PARAMS）与物品客户端扩展；
 * 全部转发到加载器无关的 {@link GuitarArmPoses}。
 */
public final class NeoForgeArmPoses {
    private NeoForgeArmPoses() {}

    public static final IArmPoseTransformer FRET = (model, entity, arm) ->
            GuitarArmPoses.applyFret(arm == HumanoidArm.LEFT ? model.leftArm : model.rightArm, entity, arm);

    public static final IArmPoseTransformer STRUM = (model, entity, arm) ->
            GuitarArmPoses.applyStrum(arm == HumanoidArm.LEFT ? model.leftArm : model.rightArm, entity, arm);

    @SuppressWarnings("unused") // 由 enumextensions.json 引用
    public static final EnumProxy<HumanoidModel.ArmPose> FRET_PARAMS = new EnumProxy<>(HumanoidModel.ArmPose.class, false, FRET);
    @SuppressWarnings("unused")
    public static final EnumProxy<HumanoidModel.ArmPose> STRUM_PARAMS = new EnumProxy<>(HumanoidModel.ArmPose.class, false, STRUM);

    /** 吉他（副手、演奏中）→ FRET；否则用原版姿势。 */
    public static final IClientItemExtensions GUITAR = new IClientItemExtensions() {
        @Override
        public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
            return GuitarArmPoses.wantsFret(entity, hand) ? FRET_PARAMS.getValue() : null;
        }

        @Override
        public boolean applyForgeHandTransform(PoseStack pose, LocalPlayer player, HumanoidArm arm, ItemStack stack,
                                               float partialTick, float equipProcess, float swingProcess) {
            return GuitarArmPoses.firstPersonGuitar(pose, player, arm, stack, equipProcess);
        }
    };

    /** 拨片（主手、演奏中、副手有吉他）→ STRUM。 */
    public static final IClientItemExtensions PICK = new IClientItemExtensions() {
        @Override
        public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
            return GuitarArmPoses.wantsStrum(entity, hand) ? STRUM_PARAMS.getValue() : null;
        }

        @Override
        public boolean applyForgeHandTransform(PoseStack pose, LocalPlayer player, HumanoidArm arm, ItemStack stack,
                                               float partialTick, float equipProcess, float swingProcess) {
            return GuitarArmPoses.firstPersonPick(pose, player, arm, stack);
        }
    };
}
