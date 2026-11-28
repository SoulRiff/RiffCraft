package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.riffcraft.item.GuitarItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * 把吉他画在玩家身上：任一手拿着吉他时斜挎在胸前（像背着琴带），演奏时贴近身体。
 * 吉他模型自身的第三人称变换缩放为 0，所以手里不会再画一把。模型长 28 单位 × 0.68 ≈ 1.2 格（玩家模型偏宽，按真实 1 米会显小）。
 */
public class GuitarBodyLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    public static final float SCALE = 0.9f;
    /** 现有模型琴身偏薄：临时把厚度方向放大（第 4 期新模型按真实厚度建模后改回 1）。 */
    public static final float THICKNESS = 1.0f;   // 新模型自带真实厚度（第 4b 期）

    public GuitarBodyLayer(RenderLayerParent<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        ItemStack guitar = GuitarPose.guitarStack(player);
        if (guitar.isEmpty()) return;
        boolean playing = GuitarArmPoses.isPlaying(player);

        pose.pushPose();
        getParentModel().body.translateAndRotate(pose);
        StrapRenderer.render(pose, buffers, light, guitar, playing);
        GuitarPose.applyBodyToGuitar(pose, playing);
        ItemStack shown = guitar;
        if (guitar.has(dev.riffcraft.ModRegistry.STRAP.get())) {    // 背在身上时背带由 StrapRenderer 画，模型上那段不要再画
            shown = guitar.copy();
            shown.remove(dev.riffcraft.ModRegistry.STRAP.get());
        }
        Minecraft.getInstance().getItemRenderer().renderStatic(shown, ItemDisplayContext.NONE, light,
                OverlayTexture.NO_OVERLAY, pose, buffers, player.level(), player.getId());
        pose.popPose();
    }
}
