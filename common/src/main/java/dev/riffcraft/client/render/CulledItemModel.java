package dev.riffcraft.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.riffcraft.platform.ClientHooks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.joml.FrustumIntersection;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 在世界里画很多件"面很多的物品模型"（展示架上的吉他）时的快速画法：结果和 ItemRenderer.renderStatic（NONE 变换）一样，
 * 但背对眼睛的面、整件都在屏幕外的模型在 CPU 上就跳过，也不走半透明层的逐面排序。
 * 眼睛的位置从"投影 × 视图 × 当前 pose"反解，所以走路晃动、望远镜都算在内；
 * 投影不是透视（光影的阴影、界面里的预览）时没有"眼睛"，全部照画。只用于本模组的物品（染色直接问 {@link ClientHooks#itemColor}）。只在渲染线程用。
 */
public final class CulledItemModel {
    private CulledItemModel() {}

    /** 一个模型的全部四边形：每面 4 个顶点 × (x, y, z, u, v)，加平面方程（法线、常数）、着色用的方向法线和染色编号（-1 = 不染）。 */
    record Mesh(int count, float[] vertices, float[] planes, Direction[] shade, int[] tint, float cx, float cy, float cz, float radius) {
        /** 眼睛在 (ex, ey, ez) 时能不能看见第 i 面的正面；留一点余量，侧对着的面照画。 */
        boolean faces(int i, float ex, float ey, float ez) {
            int p = i * 4;
            return planes[p] * ex + planes[p + 1] * ey + planes[p + 2] * ez + planes[p + 3] > -1e-4f;
        }
    }

    private static final int VERTEX_FLOATS = 5;
    private static final int QUAD_FLOATS = 4 * VERTEX_FLOATS;
    /** 模型重载后旧的 BakedModel 不再被引用，缓存项随之消失。 */
    private static final Map<BakedModel, Mesh> CACHE = new WeakHashMap<>();
    private static final RandomSource RANDOM = RandomSource.create();
    private static final Matrix4f CLIP = new Matrix4f();
    private static final Vector3f EYE = new Vector3f(), NORMAL = new Vector3f(), POS = new Vector3f();
    private static final FrustumIntersection FRUSTUM = new FrustumIntersection();

    public static void render(ItemStack stack, Level level, int seed, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var items = Minecraft.getInstance().getItemRenderer();
        BakedModel model = items.getModel(stack, level, null, seed);
        if (model.isCustomRenderer() || stack.hasFoil()) {
            items.renderStatic(stack, ItemDisplayContext.NONE, light, overlay, pose, buffers, level, seed);
            return;
        }
        Mesh mesh = CACHE.computeIfAbsent(model, CulledItemModel::bake);
        pose.pushPose();
        pose.translate(-0.5f, -0.5f, -0.5f);
        PoseStack.Pose last = pose.last();
        CLIP.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(last.pose());
        boolean cull = isPerspective(RenderSystem.getProjectionMatrix()) && eye(CLIP, EYE);
        if (!cull || FRUSTUM.set(CLIP, false).testSphere(mesh.cx, mesh.cy, mesh.cz, mesh.radius)) {
            draw(mesh, cull, last, buffers.getBuffer(Sheets.cutoutBlockSheet()), stack, light, overlay);
        }
        pose.popPose();
    }

    private static void draw(Mesh mesh, boolean cull, PoseStack.Pose pose, VertexConsumer out, ItemStack stack, int light, int overlay) {
        float[] v = mesh.vertices;
        Matrix4f m = pose.pose();
        Direction normalOf = null;
        for (int i = 0; i < mesh.count; i++) {
            if (cull && !mesh.faces(i, EYE.x, EYE.y, EYE.z)) continue;
            Direction d = mesh.shade[i];
            if (d != normalOf) {
                pose.transformNormal(d.getStepX(), d.getStepY(), d.getStepZ(), NORMAL);
                normalOf = d;
            }
            int color = mesh.tint[i] < 0 ? -1 : ClientHooks.itemColor(stack, mesh.tint[i]);
            for (int k = i * QUAD_FLOATS, end = k + QUAD_FLOATS; k < end; k += VERTEX_FLOATS) {
                m.transformPosition(v[k], v[k + 1], v[k + 2], POS);
                out.addVertex(POS.x, POS.y, POS.z, color, v[k + 3], v[k + 4], overlay, light, NORMAL.x, NORMAL.y, NORMAL.z);
            }
        }
    }

    /** 透视投影的 w 随深度变（m33 = 0）；正交投影的 w 恒为 1。 */
    static boolean isPerspective(Matrix4f projection) { return Math.abs(projection.m33()) < 0.5f; }

    /** 眼睛是裁剪坐标 x = y = w = 0 的那一点。解不出来（矩阵退化）返回 false。 */
    static boolean eye(Matrix4f clip, Vector3f dest) {
        Matrix3f a = new Matrix3f(
                clip.m00(), clip.m01(), clip.m03(),
                clip.m10(), clip.m11(), clip.m13(),
                clip.m20(), clip.m21(), clip.m23());
        if (Math.abs(a.determinant()) < 1e-12f) return false;
        a.invert().transform(dest.set(-clip.m30(), -clip.m31(), -clip.m33()));
        return dest.isFinite();
    }

    private static Mesh bake(BakedModel model) {
        List<BakedQuad> quads = new ArrayList<>();
        for (Direction side : Direction.values()) {
            RANDOM.setSeed(42L);
            quads.addAll(model.getQuads(null, side, RANDOM));
        }
        RANDOM.setSeed(42L);
        quads.addAll(model.getQuads(null, null, RANDOM));
        return bake(quads);
    }

    static Mesh bake(List<BakedQuad> quads) {
        float[] vertices = new float[quads.size() * QUAD_FLOATS];
        Direction[] shade = new Direction[quads.size()];
        int[] tint = new int[quads.size()];
        for (int i = 0; i < shade.length; i++) {
            BakedQuad q = quads.get(i);
            shade[i] = q.getDirection();
            tint[i] = q.getTintIndex();
            int[] raw = q.getVertices();
            int stride = raw.length / 4;    // 位置在 0-2，UV 在 4-5（DefaultVertexFormat.BLOCK）
            for (int c = 0; c < 4; c++) {
                int from = c * stride, to = i * QUAD_FLOATS + c * VERTEX_FLOATS;
                for (int k = 0; k < 3; k++) vertices[to + k] = Float.intBitsToFloat(raw[from + k]);
                vertices[to + 3] = Float.intBitsToFloat(raw[from + 4]);
                vertices[to + 4] = Float.intBitsToFloat(raw[from + 5]);
            }
        }
        return mesh(vertices, shade, tint);
    }

    /** 由顶点算出每面的平面（真实几何法线，斜放的零件也对）和整体包围球。 */
    static Mesh mesh(float[] v, Direction[] shade, int[] tint) {
        int n = shade.length;
        float[] planes = new float[n * 4];
        Vector3f lo = new Vector3f(Float.MAX_VALUE), hi = new Vector3f(-Float.MAX_VALUE);
        Vector3f a = new Vector3f(), b = new Vector3f(), normal = new Vector3f(), p = new Vector3f();
        for (int i = 0; i < n; i++) {
            int k = i * QUAD_FLOATS;
            // 两条对角线叉乘：四边形有一条边长度为 0 时也有正确的法线
            a.set(v[k + 10] - v[k], v[k + 11] - v[k + 1], v[k + 12] - v[k + 2]);
            b.set(v[k + 15] - v[k + 5], v[k + 16] - v[k + 6], v[k + 17] - v[k + 7]);
            a.cross(b, normal);
            if (normal.lengthSquared() > 0) normal.normalize();
            planes[i * 4] = normal.x;
            planes[i * 4 + 1] = normal.y;
            planes[i * 4 + 2] = normal.z;
            planes[i * 4 + 3] = -normal.dot(v[k], v[k + 1], v[k + 2]);
            for (int c = 0; c < 4; c++) {
                p.set(v[k + c * VERTEX_FLOATS], v[k + c * VERTEX_FLOATS + 1], v[k + c * VERTEX_FLOATS + 2]);
                lo.min(p);
                hi.max(p);
            }
        }
        if (n == 0) return new Mesh(0, v, planes, shade, tint, 0, 0, 0, 0);
        return new Mesh(n, v, planes, shade, tint, (lo.x + hi.x) / 2, (lo.y + hi.y) / 2, (lo.z + hi.z) / 2, lo.distance(hi) / 2);
    }
}
