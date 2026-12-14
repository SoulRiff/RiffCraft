package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.block.RecordingDeskBlock;
import dev.riffcraft.block.RecordingDeskBlockEntity;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.play.PlaybackClient;
import dev.riffcraft.jam.play.SongPlayback;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * 录音台会动的部分（§16，构建者决定 12）：磁带轴、6 条电平表（一颗颗灯平滑地走）、预备拍时跟着拍子闪的红灯
 * （走带键上方的 REC 灯、灯箱的 REC 字、音箱电源灯）、上传中琥珀色灯闪烁。
 * 常亮的状态（PLAY / REC 灯、灯箱亮字、琥珀色灯箱边框、音箱电源灯颜色）是方块状态 + multipart，不在这里画。
 * <p>只在主格画（方块实体只在主格）。部件模型和它们的位置都来自 tools/gen_desk.py（models/part/desk_*.json、
 * riffcraft_parts/recording_desk.json），坐标是朝北的主格坐标系，按 FACING 绕主格中心转过去（和 blockstate 的 y 旋转一样）。
 * 状态全部来自客户端已有的 {@link DeskStates}（录音阶段、开始时刻、BPM）和 {@link PlaybackClient#PLAYBACKS}（电平），
 * 时间用同步的服务器时钟，所以每个客户端看到的相位一样；没有这台的状态时只画静止的磁带轴。
 */
public class RecordingDeskRenderer implements BlockEntityRenderer<RecordingDeskBlockEntity> {
    static final ResourceLocation REEL = RiffCraft.id("part/desk_reel");
    /** 预备拍时跟着拍子闪的红灯：走带键上方的 REC 灯、灯箱的 REC 字、两只音箱的电源灯（亮的那一半拍画上去）。 */
    static final ResourceLocation[] REC_BLINK = {
            RiffCraft.id("part/desk_lamp_rec_on"), RiffCraft.id("part/desk_sign_rec_on"), RiffCraft.id("part/desk_spk_led_red")};
    static final ResourceLocation LAMP_AMBER = RiffCraft.id("part/desk_lamp_amber_on");
    static final ResourceLocation[] METER = {
            RiffCraft.id("part/desk_meter_g"), RiffCraft.id("part/desk_meter_y"), RiffCraft.id("part/desk_meter_r")};
    static final ResourceLocation LAYOUT = PartLayout.file("recording_desk");

    /** 电平表读数（第 1–4 轨 + L + R），每帧复用。 */
    private final float[] meters = new float[DeskVisuals.METERS];
    /** 这一帧取好的部件模型（重载资源后会换，所以每帧取一次，不跨帧缓存）。 */
    private final BakedModel[] meterModels = new BakedModel[METER.length];

    public RecordingDeskRenderer(BlockEntityRendererProvider.Context ctx) {}

    @Override
    public void render(RecordingDeskBlockEntity be, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof RecordingDeskBlock) || state.getValue(RecordingDeskBlock.CELL) != 0) return;
        PartLayout layout = PartLayout.get(LAYOUT);
        DeskVisuals v = visuals(be.getBlockPos());
        VertexConsumer vc = PartModels.buffer(buffers);

        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.mulPose(Axis.YP.rotationDegrees(yRot(state.getValue(RecordingDeskBlock.FACING))));
        pose.translate(-0.5, 0, -0.5);

        // 磁带轴：绕竖轴转，两个同角度；吃方块光照（不发光）
        BakedModel reel = PartModels.get(REEL);
        for (PartLayout.Vec p : layout.reelPivots()) {
            pose.pushPose();
            pose.translate(p.x() / 16, p.y() / 16, p.z() / 16);
            if (v != null && v.reelDeg() != 0f) pose.mulPose(Axis.YP.rotationDegrees(v.reelDeg()));
            PartModels.render(pose, vc, reel, light, overlay);
            pose.popPose();
        }
        if (v != null) {
            drawMeters(pose, vc, layout.meters(), v.meterFill(), overlay);
            if (v.recBlinkOn()) for (ResourceLocation id : REC_BLINK) PartModels.render(pose, vc, PartModels.get(id), LightTexture.FULL_BRIGHT, overlay);
            if (v.amberOn()) PartModels.render(pose, vc, PartModels.get(LAMP_AMBER), LightTexture.FULL_BRIGHT, overlay);
        }
        pose.popPose();
    }

    /** 每条表从第一颗灯起点亮 {@link DeskVisuals#leds} 颗，颜色按生成器写的颜色带；全部 FULL_BRIGHT，暗处也看得见。 */
    private void drawMeters(PoseStack pose, VertexConsumer vc, List<PartLayout.Meter> meters, float[] fill, int overlay) {
        for (int c = 0; c < METER.length; c++) meterModels[c] = null;
        for (int row = 0; row < meters.size() && row < fill.length; row++) {
            PartLayout.Meter m = meters.get(row);
            int lit = DeskVisuals.leds(fill[row], m.count());
            for (int k = 0; k < lit; k++) {
                int c = k >= m.redFrom() ? 2 : k >= m.yellowFrom() ? 1 : 0;
                if (meterModels[c] == null) meterModels[c] = PartModels.get(METER[c]);
                pose.pushPose();
                pose.translate((m.origin().x() + k * m.step().x()) / 16, (m.origin().y() + k * m.step().y()) / 16,
                        (m.origin().z() + k * m.step().z()) / 16);
                PartModels.render(pose, vc, meterModels[c], LightTexture.FULL_BRIGHT, overlay);
                pose.popPose();
            }
        }
    }

    /** 这一帧的动画状态；客户端还没有这台的状态（或时钟没同步）时为 null。 */
    private DeskVisuals visuals(BlockPos pos) {
        SongState st = DeskStates.CLIENT.get(pos);
        if (st == null || !ClockClient.SYNC.synced()) return null;
        long serverNow = ClockClient.SYNC.serverNowMs(System.nanoTime());
        SongPlayback pb = PlaybackClient.PLAYBACKS.get(pos);
        for (int i = 0; i < 4; i++) meters[i] = pb == null ? 0f : pb.meter(i);
        meters[4] = meters[5] = pb == null ? 0f : pb.masterMeter();
        long startedAt = st.song().startedAtServerMs();
        return DeskVisuals.of(st.phase(), st.phaseStartedAtServerMs(), startedAt >= 0, startedAt, st.song().bpm(), meters, serverNow);
    }

    /** 朝北的模型转到 facing：和 blockstate 的 "y"（北 0、东 90、南 180、西 270）同一个旋转。 */
    static float yRot(Direction facing) { return 180f - facing.toYRot(); }

    private static boolean renderOffScreen;

    /** Fabric 没有 NeoForge 的 getRenderBoundingBox：整套 2 × 2 的磁带轴和电平表在邻格上，改为不按区块段剔除。 */
    public static void setRenderOffScreen(boolean value) { renderOffScreen = value; }

    @Override
    public boolean shouldRenderOffScreen(RecordingDeskBlockEntity be) { return renderOffScreen; }

    // 不加 @Override（见 GuitarDisplayRenderer）：NeoForge 的 IBlockEntityRendererExtension.getRenderBoundingBox 擦除后的签名。
    // 整套占主格和右边一格、上下两格；右边是哪一侧随朝向变，所以四个朝向都包进去（3 × 2 × 3）。
    public AABB getRenderBoundingBox(net.minecraft.world.level.block.entity.BlockEntity be) {
        return renderBox(be.getBlockPos());
    }

    static AABB renderBox(BlockPos main) {
        return new AABB(main.getX() - 1, main.getY(), main.getZ() - 1, main.getX() + 2, main.getY() + 2, main.getZ() + 2);
    }
}
