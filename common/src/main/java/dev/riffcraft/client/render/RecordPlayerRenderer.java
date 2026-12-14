package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.api.SongSource;
import dev.riffcraft.block.RecordPlayerBlock;
import dev.riffcraft.block.RecordPlayerBlockEntity;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.net.SongPayloads.SongState;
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
 * 唱机会动的部分（§16，构建者决定 12）：唱盘（有唱片时唱片一起）按 33⅓ 转/分转，唱臂放上 / 抬起。
 * 电源灯是方块状态 + multipart，不在这里画。
 * <p>只在主格（Hi-Fi 柜）画，部件画到上面一格（唱机本体）。部件模型和位置来自 tools/gen_turntable.py
 * （models/part/turntable_*.json、tonearm.json，riffcraft_parts/record_player.json），坐标是朝北的主格坐标系，
 * 按 FACING 绕主格中心转过去（和 blockstate 的 y 旋转一样，同 {@link RecordingDeskRenderer#yRot}）。
 * <ul>
 * <li>转动的只有轴和标签层（用户选"只转标签纹路"）：唱盘、唱片是台阶圆，转到非 90° 外沿会锯齿，所以不转。</li>
 * <li>唱盘角度：{@link DeskStates#CLIENT} 里这台的 SongState（来源 PLAYER）的开始时刻 + 同步的服务器时钟
 *     （{@link PlayerVisuals#platterDeg}），所以每个客户端看到的角度一样；没在放 / 没有状态 / 时钟没同步时停在上次的角度。
 *     从上往下看顺时针转（真唱机的方向）。</li>
 * <li>唱臂：方块状态 playing（服务器写的电源灯）且槽里有唱片时放上，否则抬起；变化时刻由方块实体按本机时间记下
 *     （{@link RecordPlayerBlockEntity#armChangedAt}），{@link PlayerVisuals#armDeg} 过渡，纯视觉。</li>
 * </ul>
 */
public class RecordPlayerRenderer implements BlockEntityRenderer<RecordPlayerBlockEntity> {
    static final ResourceLocation PLATTER = RiffCraft.id("part/turntable_platter");
    static final ResourceLocation DISC = RiffCraft.id("part/turntable_disc");
    static final ResourceLocation SPINDLE = RiffCraft.id("part/turntable_spindle");
    static final ResourceLocation LABEL = RiffCraft.id("part/turntable_label");
    static final ResourceLocation ARM = RiffCraft.id("part/tonearm");
    static final ResourceLocation LAYOUT = PartLayout.file("record_player");

    /** 上面一格的坐标（取光照用；只在渲染线程用，每帧复用，不新建）。 */
    private final BlockPos.MutableBlockPos above = new BlockPos.MutableBlockPos();

    public RecordPlayerRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(RecordPlayerBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof RecordPlayerBlock) || state.getValue(RecordPlayerBlock.CELL) != 0) return;
        PartLayout.Turntable t = PartLayout.get(LAYOUT).turntable();
        if (t == null) return;   // 读不到部件位置（已记日志）：只剩方块模型
        // 部件在上面一格：用那一格的光照（主格是 Hi-Fi 柜，柜子里面暗）
        int lightAbove = be.getLevel() == null ? light : LevelRenderer.getLightColor(be.getLevel(), above.setWithOffset(be.getBlockPos(), Direction.UP));
        boolean hasDisc = !be.disc().isEmpty();
        float platter = platterDeg(be);
        long nowMs = Util.getMillis();
        boolean armDown = hasDisc && state.getValue(RecordPlayerBlock.PLAYING);
        float arm = PlayerVisuals.armDeg(armDown, be.armChangedAt(armDown, nowMs), nowMs, t.armRestDeg(), t.armPlayDeg());
        VertexConsumer vc = PartModels.buffer(buffers);

        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(RecordingDeskRenderer.yRot(state.getValue(RecordPlayerBlock.FACING))));
        pose.translate(-0.5, 0, -0.5);

        // 唱盘、唱片（台阶圆，连同金边、黑边）不转，外沿始终干净；轴和标签层（红标签、印字条、纹路反光）
        // 绕唱盘中心转，从上往下看顺时针（绕 +y 的负角度）
        pose.pushPose();
        translate(pose, t.platterCenter());
        PartModels.render(pose, vc, PartModels.get(PLATTER), lightAbove, overlay);
        if (hasDisc) PartModels.render(pose, vc, PartModels.get(DISC), lightAbove, overlay);
        if (platter != 0f) pose.mulPose(Axis.YP.rotationDegrees(-platter));
        PartModels.render(pose, vc, PartModels.get(SPINDLE), lightAbove, overlay);
        if (hasDisc) PartModels.render(pose, vc, PartModels.get(LABEL), lightAbove, overlay);
        pose.popPose();

        // 唱臂：绕转轴转（和 preview_sets.pose 同一个约定）
        pose.pushPose();
        translate(pose, t.armPivot());
        if (arm != 0f) pose.mulPose(Axis.YP.rotationDegrees(arm));
        PartModels.render(pose, vc, PartModels.get(ARM), lightAbove, overlay);
        pose.popPose();

        pose.popPose();
    }

    private static void translate(PoseStack pose, PartLayout.Vec p) {
        pose.translate(p.x() / 16, p.y() / 16, p.z() / 16);
    }

    /** 这一帧的唱盘角度：在放就按服务器时钟算并记进方块实体；否则停在方块实体记着的角度。 */
    private static float platterDeg(RecordPlayerBlockEntity be) {
        SongState st = DeskStates.CLIENT.get(be.getBlockPos());
        if (st == null || st.source() != SongSource.PLAYER || st.song().startedAtServerMs() < 0 || be.disc().isEmpty()
                || !ClockClient.SYNC.synced()) {
            return be.platterDeg();
        }
        float deg = PlayerVisuals.platterDeg(st.song().startedAtServerMs(), ClockClient.SYNC.serverNowMs(System.nanoTime()));
        be.platterDeg(deg);
        return deg;
    }

    private static boolean renderOffScreen;

    /** Fabric 没有 NeoForge 的 getRenderBoundingBox：唱盘和唱臂在上面一格（可能在另一个区块段），改为不按区块段剔除。 */
    public static void setRenderOffScreen(boolean value) { renderOffScreen = value; }

    @Override
    public boolean shouldRenderOffScreen(RecordPlayerBlockEntity be) { return renderOffScreen; }

    // 不加 @Override（见 GuitarDisplayRenderer）：NeoForge 的 IBlockEntityRendererExtension.getRenderBoundingBox 擦除后的签名。
    // 包围盒存在方块实体上（每帧不新建）。
    public AABB getRenderBoundingBox(net.minecraft.world.level.block.entity.BlockEntity be) {
        return be instanceof RecordPlayerBlockEntity rp ? rp.renderBox() : RecordPlayerBlockEntity.renderBox(be.getBlockPos());
    }
}
