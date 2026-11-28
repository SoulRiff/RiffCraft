package dev.riffcraft.client.render;

import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.client.play.StrumAnimator;
import dev.riffcraft.item.GuitarItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.common.asm.enumextension.EnumProxy;
import net.neoforged.neoforge.client.IArmPoseTransformer;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

/**
 * 演奏姿势：副手吉他 → 左臂抬起按琴颈（FRET）；主手拨片 → 右臂随输入电平拨弦（STRUM）。
 * 两个姿势通过 META-INF/enumextensions.json 加进 HumanoidModel.ArmPose。
 */
public final class GuitarArmPoses {
    private GuitarArmPoses() {}

    // 坐标约定：xRot 负 = 手臂向前抬；对左臂，yRot 负 = 指向身体外侧（左边），正 = 指向身体内侧
    public static final IArmPoseTransformer FRET = (model, entity, arm) -> {
        ModelPart p = part(model, arm);
        float side = arm == HumanoidArm.LEFT ? 1f : -1f;
        // 左手向前、偏左、接近肩高，扶住斜向左上的琴颈
        p.xRot = -1.3f;
        p.yRot = -0.25f * side;
        p.zRot = 0f;
    };

    public static final IArmPoseTransformer STRUM = (model, entity, arm) -> {
        ModelPart p = part(model, arm);
        float side = arm == HumanoidArm.RIGHT ? 1f : -1f;
        float strum = (StrumAnimator.armPitch(levelOf(entity), System.nanoTime() / 1e9) - StrumAnimator.REST)
                * dev.riffcraft.item.PickItem.forceOf(entity.getMainHandItem());   // 厚拨片动作更扎实
        if (entity.getOffhandItem().getItem() instanceof GuitarItem g && g.isAcoustic()) {
            // 木吉他：右肩向外抬（手肘架到琴体上沿），前臂从上往下压到音孔处拨弦
            p.xRot = -1.25f + strum * 0.8f;
            p.yRot = -0.6f * side;
            p.zRot = 0.3f * side;
        } else {
            // 电吉他：右手向前、往身体内侧收到琴弦上
            p.xRot = -0.95f + strum;
            p.yRot = -0.45f * side;
            p.zRot = 0f;
        }
    };

    @SuppressWarnings("unused") // 由 enumextensions.json 引用
    public static final EnumProxy<HumanoidModel.ArmPose> FRET_PARAMS = new EnumProxy<>(HumanoidModel.ArmPose.class, false, FRET);
    @SuppressWarnings("unused")
    public static final EnumProxy<HumanoidModel.ArmPose> STRUM_PARAMS = new EnumProxy<>(HumanoidModel.ArmPose.class, false, STRUM);

    private static ModelPart part(HumanoidModel<?> model, HumanoidArm arm) {
        return arm == HumanoidArm.LEFT ? model.leftArm : model.rightArm;
    }

    /** 实体是否在演奏：本地玩家看客户端状态，其他玩家看服务器转发的状态。 */
    public static boolean isPlaying(LivingEntity e) {
        if (e == Minecraft.getInstance().player) return ClientAudio.isPlaying();
        return dev.riffcraft.client.play.RemoteStates.playing(e.getId());
    }

    public static float levelOf(LivingEntity e) {
        if (e == Minecraft.getInstance().player) return ClientAudio.localLevel();
        return dev.riffcraft.client.play.RemoteStates.level(e.getId());
    }

    /** 吉他（副手、演奏中）→ FRET；否则用原版姿势。 */
    public static final IClientItemExtensions GUITAR = new IClientItemExtensions() {
        @Override
        public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
            return hand == InteractionHand.OFF_HAND && isPlaying(entity) ? FRET_PARAMS.getValue() : null;
        }

        @Override
        public boolean applyForgeHandTransform(com.mojang.blaze3d.vertex.PoseStack pose, net.minecraft.client.player.LocalPlayer player,
                                               HumanoidArm arm, ItemStack stack, float partialTick, float equipProcess, float swingProcess) {
            // 方案 A：抱在怀里低头看琴——琴身在画面下方偏右、贴近镜头，琴颈斜向左上伸出画面，琴面朝上被斜看，露出侧面。
            // 弹奏时抬高一点并随电平轻微晃动；拿着没弹时同样抱着，只是放低一些。
            boolean playing = ClientAudio.isPlaying() && player.getOffhandItem() == stack;
            float bob = playing ? (float) Math.sin(System.nanoTime() / 1e9 * 2.0) * 0.006f * ClientAudio.localLevel() : 0f;
            float lower = playing ? 0f : 0.16f + equipProcess * 0.6f;
            pose.translate(0.36f, -0.70f - lower + bob, -0.92f);
            pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(72f));    // 琴颈指向左边、略微上扬
            pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(55f));    // 绕琴颈转：琴面朝上，露出侧面
            pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-12f));   // 琴头稍微伸向远处
            return true;
        }
    };

    /** 拨片（主手、演奏中、副手有吉他）→ STRUM；第一人称里拨片随电平在琴弦上方上下扫动。 */
    public static final IClientItemExtensions PICK = new IClientItemExtensions() {
        @Override
        public HumanoidModel.ArmPose getArmPose(LivingEntity entity, InteractionHand hand, ItemStack stack) {
            return hand == InteractionHand.MAIN_HAND && isPlaying(entity) && entity.getOffhandItem().getItem() instanceof GuitarItem
                    ? STRUM_PARAMS.getValue() : null;
        }

        @Override
        public boolean applyForgeHandTransform(com.mojang.blaze3d.vertex.PoseStack pose, net.minecraft.client.player.LocalPlayer player,
                                               HumanoidArm arm, ItemStack stack, float partialTick, float equipProcess, float swingProcess) {
            if (!ClientAudio.isPlaying() || player.getMainHandItem() != stack) return false;
            float side = arm == HumanoidArm.RIGHT ? 1f : -1f;
            float strum = (StrumAnimator.armPitch(ClientAudio.localLevel(), System.nanoTime() / 1e9) - StrumAnimator.REST)
                    * dev.riffcraft.item.PickItem.forceOf(stack);
            // 拨片停在画面右下、琴弦上方；电平越大，上下扫动越大
            pose.translate(0.26f * side, -0.34f + strum * 0.12f, -0.52f);
            pose.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(-20f * side + strum * 25f));
            pose.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-30f));
            pose.scale(0.5f, 0.5f, 0.5f);
            return true;
        }
    };

}
