package dev.riffcraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.riffcraft.ModRegistry;
import dev.riffcraft.item.GuitarItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 背带：从琴尾背带钉绕到右后腰，斜跨背后到左肩，再从胸前下到琴角背带钉。
 * 输入的 pose 是玩家身体空间（已 body.translateAndRotate；+Y 向下，−Z 身体正面，单位：格）。
 * 贴图直接用原版对应颜色的羊毛，资源包（如零雾构想）会自动替换成它的羊毛和光影。
 */
public final class StrapRenderer {
    private StrapRenderer() {}

    private static final float HALF_WIDTH = 1.5f / 16f / 2f;   // 带宽 1.5 像素（≈5 cm）

    public static void render(PoseStack pose, MultiBufferSource buffers, int light, ItemStack guitar, boolean playing) {
        var color = guitar.get(ModRegistry.STRAP.get());
        if (color == null || !(guitar.getItem() instanceof GuitarItem g) || g.entry() == null) return;
        float[] pins = g.entry().strapPins();
        Vector3f tail = pinToBody(pins[0], pins[1], playing);
        Vector3f horn = pinToBody(pins[2], pins[3], playing);
        Vector3f[] path = {
                tail,
                new Vector3f(-0.27f, 0.62f, -0.05f),   // 右胯侧面
                new Vector3f(-0.26f, 0.60f, 0.16f),    // 右后腰
                new Vector3f(0.22f, 0.00f, 0.16f),     // 背后斜上到左肩后
                new Vector3f(0.20f, -0.03f, 0.00f),    // 左肩顶
                new Vector3f(0.18f, 0.05f, -0.16f),    // 左胸前
                horn,
        };
        TextureAtlasSprite wool = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS)
                .apply(ResourceLocation.withDefaultNamespace("block/" + color.getSerializedName() + "_wool"));
        VertexConsumer vc = buffers.getBuffer(RenderType.entityCutoutNoCull(InventoryMenu.BLOCK_ATLAS));
        Matrix4f m = pose.last().pose();
        for (int i = 0; i + 1 < path.length; i++) ribbon(vc, m, pose, path[i], path[i + 1], wool, light);
    }

    /** 吉他物品模型里的一点（模型单位）→ 身体空间。与 GuitarPose 和物品渲染的居中平移一致。 */
    private static Vector3f pinToBody(float mx, float my, boolean playing) {
        PoseStack p = new PoseStack();
        GuitarPose.applyBodyToGuitar(p, playing);
        p.translate(-0.5f, -0.5f, -0.5f);
        return p.last().pose().transformPosition(new Vector3f(mx / 16f, my / 16f, 0.5f));
    }

    private static void ribbon(VertexConsumer vc, Matrix4f m, PoseStack pose, Vector3f a, Vector3f b, TextureAtlasSprite s, int light) {
        Vector3f dir = new Vector3f(b).sub(a);
        Vector3f side = new Vector3f(dir).cross(0f, 0f, 1f);
        if (side.lengthSquared() < 1e-6f) side.set(1f, 0f, 0f);
        side.normalize(HALF_WIDTH);
        Vector3f n = new Vector3f(side).cross(dir).normalize();
        float u0 = s.getU0(), u1 = s.getU(0.25f), v0 = s.getV0(), v1 = s.getV1();
        vertex(vc, m, pose, new Vector3f(a).sub(side), u0, v0, n, light);
        vertex(vc, m, pose, new Vector3f(a).add(side), u1, v0, n, light);
        vertex(vc, m, pose, new Vector3f(b).add(side), u1, v1, n, light);
        vertex(vc, m, pose, new Vector3f(b).sub(side), u0, v1, n, light);
    }

    private static void vertex(VertexConsumer vc, Matrix4f m, PoseStack pose, Vector3f p, float u, float v, Vector3f n, int light) {
        vc.addVertex(m, p.x, p.y, p.z).setColor(255, 255, 255, 255).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(pose.last(), n.x, n.y, n.z);
    }
}
