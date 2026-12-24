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
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * 演奏姿势的加载器无关数学：副手吉他 → 左臂抬起按琴颈（FRET）；主手拨片 → 右臂随输入电平拨弦（STRUM）。
 * NeoForge 的 ArmPose 枚举扩展与 IClientItemExtensions 在 platform.neoforge.client.NeoForgeArmPoses 里只转发到这里；
 * Fabric 由 HumanoidModel 的 mixin 在 poseRightArm / poseLeftArm 的 TAIL（原版摆完手臂之后）调用同样的静态方法，
 * 第一人称由 ItemInHandRenderer 的 mixin 调用 firstPersonGuitar / firstPersonPick。
 */
public final class GuitarArmPoses {
    private GuitarArmPoses() {}

    /** 冻结的动画时刻（纳秒）；Long.MIN_VALUE = 不冻结，用实时。只在渲染线程。 */
    private static long frozenNanos = Long.MIN_VALUE;

    /**
     * 把扫弦动画的时刻冻结在 nanos：投影要用同一个姿势画两遍（先只写深度、再画颜色），两遍的手臂必须完全重合，
     * 否则晃动的手臂在两遍之间差一点点，颜色那遍会被自己的深度挡掉、出现闪烁的缺口。用完必须 {@link #unfreezeTime}。
     */
    public static void freezeTime(long nanos) { frozenNanos = nanos; }

    public static void unfreezeTime() { frozenNanos = Long.MIN_VALUE; }

    /** 扫弦动画用的时刻：冻结时为冻结值，否则 System.nanoTime()。 */
    public static long animNanos() {
        long f = frozenNanos;
        return f != Long.MIN_VALUE ? f : System.nanoTime();
    }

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
        float strum = (StrumAnimator.armPitch(levelOf(entity), animNanos() / 1e9) - StrumAnimator.REST)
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

    /** 拿着没弹 → 弹奏的过渡：0..1，约 0.2 秒走完。只在渲染线程。 */
    private static float playBlend;
    private static long blendNanos = Long.MIN_VALUE;

    private static float playBlend(boolean playing) {
        long now = System.nanoTime();
        float step = blendNanos == Long.MIN_VALUE ? 1f : Math.min(1f, (now - blendNanos) / 0.2e9f);
        blendNanos = now;
        playBlend = playing ? Math.min(1f, playBlend + step) : Math.max(0f, playBlend - step);
        return playBlend * playBlend * (3f - 2f * playBlend);
    }

    /**
     * 第一人称吉他的摆放：像低头看自己抱着的琴——琴身在右下，琴颈斜向左上，琴面半朝上半朝自己，琴头、琴颈、琴身连成一整把。
     * 琴颈要明显上扬：接近水平时细的琴颈会落到屏幕底边外，只剩琴头和琴角露出来。blend：0 = 拿着没弹（低一些），1 = 弹奏。
     */
    static void placeGuitar(PoseStack pose, float blend, float drop) {
        pose.translate(Mth.lerp(blend, 0.46f, 0.40f), Mth.lerp(blend, -0.68f, -0.47f) - drop, -1f);
        pose.mulPose(Axis.ZP.rotationDegrees(Mth.lerp(blend, 58f, 65f)));   // 琴颈指向左上
        pose.mulPose(Axis.YP.rotationDegrees(45f));                           // 绕琴颈转：琴面半朝上
        pose.mulPose(Axis.XP.rotationDegrees(-10f));                          // 琴头稍微伸向远处
    }

    private static void placeLocalGuitar(PoseStack pose, LocalPlayer player, float equipProcess) {
        boolean playing = ClientAudio.isPlaying() && player.getOffhandItem().getItem() instanceof GuitarItem;
        float blend = playBlend(playing);
        float bob = (float) Math.sin(animNanos() / 1e9 * 2.0) * 0.006f * ClientAudio.localLevel() * blend;
        // 弹奏时不理会换手动画：琴弦一磨损物品组件就变，原版会当成换了物品，让琴一次次往下掉
        placeGuitar(pose, blend, equipProcess * 0.6f * (1f - blend) - bob);
    }

    /** 第一人称吉他（位置见 {@link #placeGuitar}），弹奏时随电平轻微晃动。返回 true 表示已处理，调用方应跳过原版变换。 */
    public static boolean firstPersonGuitar(PoseStack pose, LocalPlayer player, HumanoidArm arm, ItemStack stack,
                                            float equipProcess) {
        placeLocalGuitar(pose, player, equipProcess);
        return true;
    }

    /** 副手抱着吉他、主手空着：不画原版的空手臂，否则它正好挡在琴身前面。 */
    public static boolean hidesEmptyHand(Player player, InteractionHand hand, ItemStack stack) {
        return hand == InteractionHand.MAIN_HAND && stack.isEmpty() && player.getOffhandItem().getItem() instanceof GuitarItem;
    }

    /** 吉他模型的第一人称缩放（生成器写在 display.firstperson_* 里）。 */
    private static final float GUITAR_VIEW_SCALE = 0.85f;

    /**
     * 第一人称拨片：另一只手拿着吉他时，尖端朝下停在琴弦上方（护板中段），跟着吉他一起动；电平越大，垂直于琴弦的扫动越大。
     * 没拿吉他时返回 false，用原版的拿法。
     */
    public static boolean firstPersonPick(PoseStack pose, LocalPlayer player, HumanoidArm arm, ItemStack stack) {
        if (player.getMainHandItem() != stack || !(player.getOffhandItem().getItem() instanceof GuitarItem)) return false;
        float strum = !ClientAudio.isPlaying() ? 0f
                : (StrumAnimator.armPitch(ClientAudio.localLevel(), animNanos() / 1e9) - StrumAnimator.REST) * PickItem.forceOf(stack);
        placeLocalGuitar(pose, player, 0f);
        // 吉他模型里的一点（7.4, 9, 10.9）：琴颈和琴桥之间，尖端碰到弦面（z ≈ 9.4–10.3）
        pose.translate((7.4f / 16 - 0.5f) * GUITAR_VIEW_SCALE + strum * 0.12f, (9f / 16 - 0.5f) * GUITAR_VIEW_SCALE, (10.9f / 16 - 0.5f) * GUITAR_VIEW_SCALE);
        pose.mulPose(Axis.ZP.rotationDegrees(-35f + strum * 20f));
        pose.mulPose(Axis.XP.rotationDegrees(75f));    // 尖端转向琴弦
        pose.scale(0.8f, 0.8f, 0.8f);
        pose.translate(arm == HumanoidArm.RIGHT ? -1 / 16f : 1 / 16f, -3 / 16f, 0f);   // 抵消拨片模型自带的第一人称平移（左手时原版把 x 取反）
        return true;
    }
}
