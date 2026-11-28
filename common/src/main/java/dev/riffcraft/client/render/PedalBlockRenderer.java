package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.riffcraft.block.PedalBlock;
import dev.riffcraft.block.PedalBlockEntity;
import dev.riffcraft.block.Shapes;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.item.ItemDisplayContext;

/** 把放在地上的效果器按物品模型画出来（和效果器板上的效果器同样大小）。 */
public class PedalBlockRenderer implements BlockEntityRenderer<PedalBlockEntity> {
    private static final float SCALE = 0.5f;
    private final ItemRenderer items;

    public PedalBlockRenderer(BlockEntityRendererProvider.Context ctx) {
        this.items = ctx.getItemRenderer();
    }

    @Override
    public void render(PedalBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        if (be.pedal().isEmpty()) return;
        var facing = be.getBlockState().getValue(PedalBlock.FACING);
        pose.pushPose();
        pose.translate(0.5, SCALE * 0.5f, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-Shapes.yRot(facing)));
        pose.scale(SCALE, SCALE, SCALE);
        items.renderStatic(be.pedal(), ItemDisplayContext.NONE, light, overlay, pose, buffers, be.getLevel(), (int) be.getBlockPos().asLong());
        pose.popPose();
    }
}
