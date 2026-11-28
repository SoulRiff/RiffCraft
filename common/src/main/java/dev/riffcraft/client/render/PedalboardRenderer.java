package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.riffcraft.block.PedalboardBlock;
import dev.riffcraft.block.PedalboardBlockEntity;
import dev.riffcraft.block.Shapes;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** 把装在板子上的效果器按真实尺寸画出来，并画出效果器之间的跳线。 */
public class PedalboardRenderer implements BlockEntityRenderer<PedalboardBlockEntity> {
    /** 效果器模型（16 像素宽的物品模型）在板子上的缩放。 */
    private static final float PEDAL_SCALE = 0.5f;
    /** 板面高度（像素 2.5 / 16）。 */
    private static final float DECK_Y = 2.5f / 16f;

    private final ItemRenderer items;

    public PedalboardRenderer(BlockEntityRendererProvider.Context ctx) {
        this.items = ctx.getItemRenderer();
    }

    @Override
    public void render(PedalboardBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers,
                       int light, int overlay) {
        if (!(be.getBlockState().getBlock() instanceof PedalboardBlock block)) return;
        var facing = be.getBlockState().getValue(PedalboardBlock.FACING);
        var size = block.size();
        double[][] slots = dev.riffcraft.signal.BoardLayout.slots(size);

        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-Shapes.yRot(facing)));
        pose.translate(-0.5, 0, -0.5);

        int prev = -1;
        for (int i = 0; i < slots.length && i < be.inventory().getContainerSize(); i++) {
            ItemStack stack = be.inventory().getItem(i);
            if (stack.isEmpty()) continue;
            double mx = size.width() - slots[i][0], mz = slots[i][1];   // 观众坐标 → 朝北模型坐标
            pose.pushPose();
            pose.translate(mx, DECK_Y + PEDAL_SCALE * 0.5f, mz);
            pose.scale(PEDAL_SCALE, PEDAL_SCALE, PEDAL_SCALE);
            items.renderStatic(stack, ItemDisplayContext.NONE, light, overlay, pose, buffers, be.getLevel(), i);
            pose.popPose();
            // 板内自动跳线：上一台的输出（模型 +x 侧）→ 这一台的输入（模型 −x 侧）
            if (prev >= 0) {
                double pmx = size.width() - slots[prev][0], pmz = slots[prev][1];
                net.minecraft.world.phys.Vec3 a = new net.minecraft.world.phys.Vec3(pmx + 0.13, DECK_Y + 0.04, pmz);
                net.minecraft.world.phys.Vec3 b = new net.minecraft.world.phys.Vec3(mx - 0.13, DECK_Y + 0.04, mz);
                CableRenderer.drawCable(pose, buffers, light, a, b, dev.riffcraft.signal.CableType.PATCH, i);
            }
            prev = i;
        }
        pose.popPose();
    }

    @Override
    public boolean shouldRenderOffScreen(PedalboardBlockEntity be) { return true; }   // 多格板子超出主块范围
}
