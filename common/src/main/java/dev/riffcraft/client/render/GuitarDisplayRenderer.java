package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.riffcraft.block.GuitarDisplayBlockEntity;
import dev.riffcraft.block.GuitarStandBlock;
import dev.riffcraft.block.GuitarWallHangerBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * 展示方块里的吉他：真人比例（与身上同一缩放），正面朝方块朝向。
 * 三脚架：琴尾坐在托上、略向后靠在立杆上；展示柜：立在底座上；墙挂：琴头挂在叉上、琴身垂下。
 */
public class GuitarDisplayRenderer implements BlockEntityRenderer<GuitarDisplayBlockEntity> {
    public GuitarDisplayRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(GuitarDisplayBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        ItemStack guitar = be.getGuitar();
        if (guitar.isEmpty()) return;
        BlockState state = be.getBlockState();
        Direction facing = state.getValue(HorizontalDirectionalBlock.FACING);
        float s = GuitarBodyLayer.SCALE;
        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));   // 吉他正面（物品模型 +Z）转向方块朝向；之后 +Z = 方块正面
        if (state.getBlock() instanceof GuitarStandBlock) {
            pose.translate(0, 8 / 16.0, 4 / 16.0);                  // 琴尾落在前方 V 形托臂末端的软垫上（方块 z≈4）
            pose.mulPose(Axis.XP.rotationDegrees(-6f));             // 稍向后靠，琴颈落进顶上卡口（方块 z≈6，两叉之间）
        } else if (state.getBlock() instanceof GuitarWallHangerBlock) {
            pose.translate(0, 9 / 16.0 - 22.5 * s / 16, -3.5 / 16); // 上弦枕处（模型约 22.5 单位）卡在挂钩上，琴身贴近墙面垂下
        } else {
            pose.translate(0, 2 / 16.0, -0.05);                      // 展示柜底座上
        }
        pose.scale(s, s, s);
        pose.translate(0, 0.5, 0);                                    // 物品渲染会居中，抬回让琴尾（模型 y=0）落在原点
        Minecraft.getInstance().getItemRenderer().renderStatic(guitar, ItemDisplayContext.NONE, light, overlay, pose, buffers,
                be.getLevel(), (int) be.getBlockPos().asLong());
        pose.popPose();
    }

    private static boolean renderOffScreen;

    /**
     * Fabric 没有 NeoForge 的 getRenderBoundingBox，原版按方块实体所在的区块段剔除，两格高的展示琴上半截会被提前剔掉；
     * Fabric 客户端初始化时打开这个开关，让展示柜进全局方块实体列表。NeoForge 不调用，保持原版默认 false。
     */
    public static void setRenderOffScreen(boolean value) { renderOffScreen = value; }

    @Override
    public boolean shouldRenderOffScreen(GuitarDisplayBlockEntity be) {
        return renderOffScreen;
    }

    // 不加 @Override：common 按原版编译，原版没有这个方法。NeoForge 的 IBlockEntityRendererExtension<T>.getRenderBoundingBox(T)
    // 擦除后是 (BlockEntity)AABB，这里必须直接写擦除后的签名才能在运行时覆盖它（按原版编译时 javac 不会生成桥方法）。
    public AABB getRenderBoundingBox(net.minecraft.world.level.block.entity.BlockEntity be) {
        return new AABB(be.getBlockPos()).inflate(1, 2, 1);
    }
}
