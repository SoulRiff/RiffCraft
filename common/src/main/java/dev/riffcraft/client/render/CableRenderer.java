package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.riffcraft.entity.CableEntity;
import dev.riffcraft.signal.CableType;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.Optional;

/** 把连接线画成两端之间自然下垂的带子（和拴绳一样的画法），两端各有一小段银色插头。 */
public class CableRenderer extends EntityRenderer<CableEntity> {
    private static final int SEGMENTS = 24;
    private static final int[][] PATCH_COLORS = {{220, 60, 60}, {60, 140, 230}, {240, 200, 40}, {70, 190, 90}, {230, 120, 30}, {170, 80, 200}};

    public CableRenderer(EntityRendererProvider.Context ctx) {
        super(ctx);
    }

    @Override
    public boolean shouldRender(CableEntity e, Frustum frustum, double x, double y, double z) {
        return frustum.isVisible(e.getBoundingBoxForCulling());
    }

    @Override
    public void render(CableEntity e, float yaw, float partialTick, PoseStack pose, MultiBufferSource buffers, int light) {
        Optional<Vec3> pa = CableEntity.endPosition(e.level(), e.endA(), partialTick), pb = CableEntity.endPosition(e.level(), e.endB(), partialTick);
        if (pa.isEmpty() || pb.isEmpty()) return;
        Vec3 origin = new Vec3(Mth.lerp(partialTick, e.xo, e.getX()), Mth.lerp(partialTick, e.yo, e.getY()), Mth.lerp(partialTick, e.zo, e.getZ()));
        Vec3 a = pa.get().subtract(origin), b = pb.get().subtract(origin);
        var level = e.level();
        // 地面探测：这一点（相对坐标）正下方方块的顶面高度（相对坐标）；下面 3 格内都没有方块就算悬空
        Floor floor = (rx, ry, rz) -> {
            double wx = origin.x + rx, wy = origin.y + ry, wz = origin.z + rz;
            var p = new net.minecraft.core.BlockPos.MutableBlockPos(Mth.floor(wx), Mth.floor(wy), Mth.floor(wz));
            for (int i = 0; i < 4; i++) {
                var shape = level.getBlockState(p).getCollisionShape(level, p);
                if (!shape.isEmpty()) return p.getY() + shape.max(net.minecraft.core.Direction.Axis.Y) - origin.y;
                p.move(net.minecraft.core.Direction.DOWN);
            }
            return Double.NEGATIVE_INFINITY;
        };
        drawCable(pose, buffers, light, a, b, e.cableType(), e.getId(), floor);
    }

    /** 查询某一点（相对坐标）下方地面顶面的高度（相对坐标）。 */
    @FunctionalInterface
    public interface Floor {
        double top(double x, double y, double z);

        Floor NONE = (x, y, z) -> Double.NEGATIVE_INFINITY;
    }

    /** 也给效果器板上的短跳线用。a、b 是相对当前 pose 原点的坐标。 */
    public static void drawCable(PoseStack pose, MultiBufferSource buffers, int light, Vec3 a, Vec3 b, CableType type, int seed) {
        drawCable(pose, buffers, light, a, b, type, seed, Floor.NONE);
    }

    public static void drawCable(PoseStack pose, MultiBufferSource buffers, int light, Vec3 a, Vec3 b, CableType type, int seed, Floor floor) {
        double len = a.distanceTo(b);
        double sag = Mth.clamp(0.15 * len, 0.03, 1.5);
        float w = type == CableType.SPEAKER ? 0.035f : 0.024f;
        int[] c = switch (type) {
            case PATCH -> PATCH_COLORS[Math.floorMod(seed, PATCH_COLORS.length)];
            case SPEAKER -> new int[]{55, 55, 62};
            case INSTRUMENT_6M -> new int[]{38, 38, 42};
            default -> new int[]{24, 24, 26};
        };
        VertexConsumer vc = buffers.getBuffer(RenderType.leash());
        Matrix4f m = pose.last().pose();
        // 第一遍：水平宽度的带子；第二遍（反向）：竖直宽度的带子，看起来有粗细
        double[] ys = new double[SEGMENTS + 1];
        for (int i = 0; i <= SEGMENTS; i++) {
            float t = i / (float) SEGMENTS;
            double x = Mth.lerp(t, a.x, b.x), z = Mth.lerp(t, a.z, b.z);
            double y = dev.riffcraft.signal.CableCurve.y(a.y, b.y, sag, t);
            // 碰到地面就贴着地面（两端插头附近不处理，免得被插口所在的设备顶起来）
            if (t > 0.08f && t < 0.92f) y = dev.riffcraft.signal.CableCurve.onFloor(y, floor.top(x, y, z) + w);
            ys[i] = y;
        }
        for (int i = 0; i <= SEGMENTS; i++) pair(vc, m, a, b, ys[i], i, w, 0, c, light);
        for (int i = SEGMENTS; i >= 0; i--) pair(vc, m, a, b, ys[i], i, 0, w, c, light);
    }

    private static void pair(VertexConsumer vc, Matrix4f m, Vec3 a, Vec3 b, double y, int i, float wx, float wy, int[] c, int light) {
        float t = i / (float) SEGMENTS;
        double x = Mth.lerp(t, a.x, b.x), z = Mth.lerp(t, a.z, b.z);
        // 水平带子沿垂直于线方向的水平方向展开
        double dx = b.x - a.x, dz = b.z - a.z, h = Math.max(1e-4, Math.sqrt(dx * dx + dz * dz));
        float ox = (float) (-dz / h) * wx, oz = (float) (dx / h) * wx;
        boolean plug = t < 0.04f || t > 0.96f;
        int r = plug ? 190 : c[0], g = plug ? 190 : c[1], bl = plug ? 196 : c[2];
        vc.addVertex(m, (float) x - ox, (float) y - wy, (float) z - oz).setColor(r, g, bl, 255).setLight(light);
        vc.addVertex(m, (float) x + ox, (float) y + wy, (float) z + oz).setColor(r, g, bl, 255).setLight(light);
    }

    @Override
    public ResourceLocation getTextureLocation(CableEntity e) {
        return ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    }
}
