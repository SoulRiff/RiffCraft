package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.riffcraft.item.GuitarItem;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** 吉他挂在身上的位置：第三人称（GuitarBodyLayer）与背带（StrapRenderer）共用。 */
public final class GuitarPose {
    private GuitarPose() {}

    /** 输入：已经做过 body.translateAndRotate 的玩家模型空间（+Y 向下，−Z 是身体正面）。输出：吉他物品渲染空间。 */
    public static void applyBodyToGuitar(PoseStack pose, boolean playing) {
        pose.translate(-0.16f, 0.70f, -0.24f);   // 琴身在演奏者右胯前（模型空间 −X 是演奏者右侧）
        pose.mulPose(Axis.ZP.rotationDegrees(180f));          // 物品朝上
        pose.mulPose(Axis.YP.rotationDegrees(180f));          // 正面朝外（同时让琴颈到演奏者左侧）
        pose.mulPose(Axis.ZP.rotationDegrees(-58f));          // 琴颈指向左上
        if (playing) pose.mulPose(Axis.XP.rotationDegrees(8f));
        pose.scale(GuitarBodyLayer.SCALE, GuitarBodyLayer.SCALE, GuitarBodyLayer.SCALE * GuitarBodyLayer.THICKNESS);
    }

    /** 副手优先、其次主手的吉他；都没有返回 EMPTY。 */
    public static ItemStack guitarStack(Player p) {
        if (p.getOffhandItem().getItem() instanceof GuitarItem) return p.getOffhandItem();
        if (p.getMainHandItem().getItem() instanceof GuitarItem) return p.getMainHandItem();
        return ItemStack.EMPTY;
    }
}
