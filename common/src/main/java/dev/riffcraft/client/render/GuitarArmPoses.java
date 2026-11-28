package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.client.play.RemoteStates;
import dev.riffcraft.client.play.StrumAnimator;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.PickItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * 演奏姿势的加载器无关数学：副手吉他 → 左臂抬起按琴颈（FRET）；主手拨片 → 右臂随输入电平拨弦（STRUM）。
 * NeoForge 的 ArmPose 枚举扩展与 IClientItemExtensions 在 platform.neoforge.client.NeoForgeArmPoses 里只转发到这里；
 * Fabric 由 HumanoidModel.setupAnim / ItemInHandRenderer 的 mixin 调用同样的静态方法。
 */
public final class GuitarArmPoses {
    private GuitarArmPoses() {}

    // 坐标约定：xRot 负 = 手臂向前抬；对左臂，yRot 负 = 指向身体外侧（左边），正 = 指向身体内侧
    public static void applyFret(ModelPart p, LivingEntity entity, HumanoidArm arm) {
        float side = arm == HumanoidArm.LEFT ? 1f : -1f;
        // 左手向前、偏左、接近肩高，扶住斜向左上的琴颈
        p.xRot = -1.3f;
        p.yRot = -0.25f * side;
        p.zRot = 0f;
    }

    public static void applyStrum(ModelPart p, LivingEntity entity, HumanoidArm arm) {
        float side = arm == HumanoidArm.RIGHT ? 1f : -1f;
        float strum = (StrumAnimator.armPitch(levelOf(entity), System.nanoTime() / 1e9) - StrumAnimator.REST)
                * PickItem.forceOf(entity.getMainHandItem());   // 厚拨片动作更扎实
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
    }

    /** 副手吉他且正在演奏 → 该手臂应摆 FRET 姿势。 */
    public static boolean wantsFret(LivingEntity entity, InteractionHand hand) {
        return hand == InteractionHand.OFF_HAND && isPlaying(entity);
    }

    /** 主手拨片、正在演奏、副手有吉他 → 该手臂应摆 STRUM 姿势。 */
    public static boolean wantsStrum(LivingEntity entity, InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND && isPlaying(entity) && entity.getOffhandItem().getItem() instanceof GuitarItem;
    }

    /** 实体是否在演奏：本地玩家看客户端状态，其他玩家看服务器转发的状态。 */
    public static boolean isPlaying(LivingEntity e) {
        if (e == Minecraft.getInstance().player) return ClientAudio.isPlaying();
        return RemoteStates.playing(e.getId());
    }

    public static float levelOf(LivingEntity e) {
        if (e == Minecraft.getInstance().player) return ClientAudio.localLevel();
        return RemoteStates.level(e.getId());
    }

    /**
     * 第一人称吉他：抱在怀里低头看琴——琴身在画面下方偏右、贴近镜头，琴颈斜向左上伸出画面，琴面朝上被斜看，露出侧面。
     * 弹奏时抬高一点并随电平轻微晃动；拿着没弹时同样抱着，只是放低一些。返回 true 表示已处理，调用方应跳过原版变换。
     */
    public static boolean firstPersonGuitar(PoseStack pose, LocalPlayer player, HumanoidArm arm, ItemStack stack,
                                            float equipProcess) {
        boolean playing = ClientAudio.isPlaying() && player.getOffhandItem() == stack;
        float bob = playing ? (float) Math.sin(System.nanoTime() / 1e9 * 2.0) * 0.006f * ClientAudio.localLevel() : 0f;
        float lower = playing ? 0f : 0.16f + equipProcess * 0.6f;
        pose.translate(0.36f, -0.70f - lower + bob, -0.92f);
        pose.mulPose(Axis.ZP.rotationDegrees(72f));    // 琴颈指向左边、略微上扬
        pose.mulPose(Axis.YP.rotationDegrees(55f));    // 绕琴颈转：琴面朝上，露出侧面
        pose.mulPose(Axis.XP.rotationDegrees(-12f));   // 琴头稍微伸向远处
        return true;
    }

    /** 不带装备进度的重载（equipProcess = 0）。 */
    public static boolean firstPersonGuitar(PoseStack pose, LocalPlayer player, HumanoidArm arm, ItemStack stack) {
        return firstPersonGuitar(pose, player, arm, stack, 0f);
    }

    /** 第一人称拨片：停在画面右下、琴弦上方；电平越大，上下扫动越大。返回 true 表示已处理。 */
    public static boolean firstPersonPick(PoseStack pose, LocalPlayer player, HumanoidArm arm, ItemStack stack) {
        if (!ClientAudio.isPlaying() || player.getMainHandItem() != stack) return false;
        float side = arm == HumanoidArm.RIGHT ? 1f : -1f;
        float strum = (StrumAnimator.armPitch(ClientAudio.localLevel(), System.nanoTime() / 1e9) - StrumAnimator.REST)
                * PickItem.forceOf(stack);
        pose.translate(0.26f * side, -0.34f + strum * 0.12f, -0.52f);
        pose.mulPose(Axis.ZP.rotationDegrees(-20f * side + strum * 25f));
        pose.mulPose(Axis.XP.rotationDegrees(-30f));
        pose.scale(0.5f, 0.5f, 0.5f);
        return true;
    }
}
