package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.block.DiscBurnerBlock;
import dev.riffcraft.block.DiscBurnerBlockEntity;
import dev.riffcraft.jam.clock.ClockClient;
import net.minecraft.Util;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * 刻录机会动的部分（§16，构建者决定 12）：唱盘上的漆盘和反光层在刻录时按 33⅓ 转/分转，刻纹头沿导轨从最外圈走向标签边。
 * 刻录灯、四颗进度灯是方块状态 + multipart，不在这里画。
 * <p>只在主格画，部件在右边那格（唱盘、导轨、刻纹头）。部件模型和位置来自 tools/gen_compact.py（沿用 gen_lathe 的
 * models/part/lathe_*.json，riffcraft_parts/disc_burner.json），坐标是朝北的主格坐标系，按 FACING 绕主格中心转过去
 * （同 {@link RecordingDeskRenderer#yRot}）。
 * <ul>
 * <li>和唱机一样（Task 10 用户选"只转标签纹路"）：唱盘、漆盘是台阶圆，不转；转的只有贴在漆盘上的一层（轴、标签、刻纹反光）。</li>
 * <li>转的角度 = 同步的服务器时刻 mod 1800 ms（{@link BurnerVisuals#platterDeg}），每个客户端一样；时钟没同步时用本机时间；
 *     刻录灯灭时停在上次的角度。</li>
 * <li>刻纹头：目标 = 方块状态 progress / 4，本机时间 0.2 s 指数平滑（纯视觉）。</li>
 * </ul>
 */
public class DiscBurnerRenderer implements BlockEntityRenderer<DiscBurnerBlockEntity> {
    static final ResourceLocation PLATTER = RiffCraft.id("part/lathe_platter");
    static final ResourceLocation DISC = RiffCraft.id("part/lathe_disc");
    static final ResourceLocation SPIN = RiffCraft.id("part/lathe_spin");
    static final ResourceLocation HEAD = RiffCraft.id("part/lathe_head");
    static final ResourceLocation LAYOUT = PartLayout.file("disc_burner");

    /** 右边那格上面的空气（取光照用；只在渲染线程用，每帧复用，不新建）。 */
    private final BlockPos.MutableBlockPos upper = new BlockPos.MutableBlockPos();

    public DiscBurnerRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(DiscBurnerBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof DiscBurnerBlock) || state.getValue(DiscBurnerBlock.CELL) != 0) return;
        PartLayout.Lathe t = PartLayout.get(LAYOUT).lathe();
        if (t == null) return;   // 读不到部件位置（已记日志）：只剩方块模型
        Direction facing = state.getValue(DiscBurnerBlock.FACING);
        int lightUp = be.getLevel() == null ? light : LevelRenderer.getLightColor(be.getLevel(),
                upper.setWithOffset(be.getBlockPos(), Direction.UP).move(facing.getCounterClockWise()));
        boolean active = state.getValue(DiscBurnerBlock.ACTIVE);
        long nowMs = Util.getMillis();
        float spin = active ? platterDeg(nowMs) : be.platterDeg();
        be.platterDeg(spin);
        float target = BurnerVisuals.headTarget(state.getValue(DiscBurnerBlock.PROGRESS));
        float h = Float.isNaN(be.head()) ? target : BurnerVisuals.approach(be.head(), target, nowMs - be.headMs());
        be.head(h, nowMs);
        VertexConsumer vc = PartModels.buffer(buffers);

        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(RecordingDeskRenderer.yRot(facing)));
        pose.translate(-0.5, 0, -0.5);

        pose.pushPose();
        translate(pose, t.platterCenter().x(), t.platterCenter().y(), t.platterCenter().z());
        PartModels.render(pose, vc, PartModels.get(PLATTER), lightUp, overlay);
        if (active) {
            PartModels.render(pose, vc, PartModels.get(DISC), lightUp, overlay);
            if (spin != 0f) pose.mulPose(Axis.YP.rotationDegrees(-spin));   // 从上往下看顺时针
            PartModels.render(pose, vc, PartModels.get(SPIN), lightUp, overlay);
        }
        pose.popPose();

        PartLayout.Vec a = t.headFrom(), b = t.headTo();
        pose.pushPose();
        translate(pose, a.x() + (b.x() - a.x()) * h, a.y() + (b.y() - a.y()) * h, a.z() + (b.z() - a.z()) * h);
        PartModels.render(pose, vc, PartModels.get(HEAD), lightUp, overlay);
        pose.popPose();

        pose.popPose();
    }

    private static void translate(PoseStack pose, double x, double y, double z) { pose.translate(x / 16, y / 16, z / 16); }

    /** 刻录时的转角：同步的服务器时钟（各客户端一样）；还没同步时退回本机时间。 */
    private static float platterDeg(long localMs) {
        return BurnerVisuals.platterDeg(ClockClient.SYNC.synced() ? ClockClient.SYNC.serverNowMs(System.nanoTime()) : localMs);
    }

    private static boolean renderOffScreen;

    /** Fabric 没有 NeoForge 的 getRenderBoundingBox：唱盘和刻纹头在右边那格，改为不按区块段剔除。 */
    public static void setRenderOffScreen(boolean value) { renderOffScreen = value; }

    @Override
    public boolean shouldRenderOffScreen(DiscBurnerBlockEntity be) { return renderOffScreen; }

    // 不加 @Override（见 GuitarDisplayRenderer）：NeoForge 的 IBlockEntityRendererExtension.getRenderBoundingBox 擦除后的签名。
    // 包围盒存在方块实体上（每帧不新建）。
    public AABB getRenderBoundingBox(net.minecraft.world.level.block.entity.BlockEntity be) {
        return be instanceof DiscBurnerBlockEntity b ? b.renderBox()
                : DiscBurnerBlockEntity.renderBox(be.getBlockPos(), Direction.NORTH).inflate(1, 0, 1);
    }
}
