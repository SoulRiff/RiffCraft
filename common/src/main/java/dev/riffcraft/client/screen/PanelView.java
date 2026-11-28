package dev.riffcraft.client.screen;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.ui.KnobMath;
import dev.riffcraft.ui.PanelLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** 实物面板的绘制：面板贴图按整数倍放大；旋钮、指示灯在贴图像素网格上画（与模型同一套像素）。 */
public final class PanelView {
    private PanelView() {}

    private static final Map<String, PanelLayout> CACHE = new HashMap<>();

    /** 读 assets/riffcraft/panels/<id>.txt；没有或坏了返回 null（界面用旧样式）。 */
    public static PanelLayout load(String deviceId) {
        return load(RiffCraft.id(deviceId));
    }

    /** 读 assets/<命名空间>/panels/<路径>.txt（设备的物品/方块注册名；附属模组的设备放在自己的命名空间里）。 */
    public static PanelLayout load(ResourceLocation deviceKey) {
        return CACHE.computeIfAbsent(deviceKey.toString(), key -> {
            var rl = ResourceLocation.fromNamespaceAndPath(deviceKey.getNamespace(), "panels/" + deviceKey.getPath() + ".txt");
            try {
                var res = Minecraft.getInstance().getResourceManager().getResource(rl);
                if (res.isEmpty()) return null;
                try (InputStream in = res.get().open()) {
                    return PanelLayout.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                RiffCraft.LOG.warn("panel layout {} unreadable: {}", rl, e.toString());
                return null;
            }
        });
    }

    /** 资源重载后清缓存（贴图 id 可能变了）。 */
    public static void clear() { CACHE.clear(); }

    public static ResourceLocation textureOf(PanelLayout p) {
        ResourceLocation id = ResourceLocation.parse(p.texture());
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png");
    }

    public static void drawPanel(GuiGraphics g, PanelLayout p, int x, int y, int s) {
        g.fill(x - s, y - s, x + (p.cropW() + 1) * s, y + (p.cropH() + 1) * s, 0xFF0A0A0A);   // 一圈暗边
        g.blit(textureOf(p), x, y, p.cropW() * s, p.cropH() * s, p.cropX(), p.cropY(), p.cropW(), p.cropH(), 128, 128);
    }

    /** 旋钮：像素圆盘（外圈略暗）+ 指针 + 11 个刻度点。 */
    public static void drawKnob(GuiGraphics g, PanelLayout.Knob k, float value, int x, int y, int s, boolean hover) {
        float r = k.r();
        int cap = 0xFF000000 | k.cap(), rim = 0xFF000000 | shade(k.cap(), 0.7f), ptr = 0xFF000000 | k.pointer();
        int R = (int) Math.ceil(r + 2);
        for (int j = -R; j < R; j++) {
            for (int i = -R; i < R; i++) {
                float px = (float) Math.floor(k.u()) + i + 0.5f - k.u(), py = (float) Math.floor(k.v()) + j + 0.5f - k.v();
                float d = (float) Math.sqrt(px * px + py * py);
                if (d <= r) cell(g, x, y, s, (int) Math.floor(k.u()) + i, (int) Math.floor(k.v()) + j, d > r - 1 ? rim : cap);
            }
        }
        double a = Math.toRadians(KnobMath.angleDeg(value));
        for (float t = 0.5f; t <= r - 0.8f; t += 0.5f) {
            cell(g, x, y, s, (int) Math.floor(k.u() + Math.sin(a) * t), (int) Math.floor(k.v() - Math.cos(a) * t), ptr);
        }
        int tick = 0xFF000000 | k.tick();
        for (int n = 0; n <= 10; n++) {
            double b = Math.toRadians(-135 + 27 * n);
            float tr = r + 1.5f;
            cell(g, x, y, s, (int) Math.floor(k.u() + Math.sin(b) * tr), (int) Math.floor(k.v() - Math.cos(b) * tr), tick);
        }
        if (hover) {       // 悬停：一圈细亮边
            int cx = x + (int) (k.u() * s), cy = y + (int) (k.v() * s), rr = (int) ((r + 0.5f) * s);
            g.renderOutline(cx - rr, cy - rr, rr * 2, rr * 2, 0x80FFFFFF);
        }
    }

    public static void drawLed(GuiGraphics g, float[] led, boolean on, int x, int y, int s) {
        if (led == null) return;
        int c = on ? 0xFFF03028 : 0xFF5A1414;
        g.fill(x + (int) (led[0] * s), y + (int) (led[1] * s), x + (int) (led[2] * s), y + (int) (led[3] * s), c);
        if (on) g.fill(x + (int) (led[0] * s) - s, y + (int) (led[1] * s) - s, x + (int) (led[2] * s) + s, y + (int) (led[3] * s) + s, 0x40F03028);
    }

    private static void cell(GuiGraphics g, int x, int y, int s, int u, int v, int argb) {
        g.fill(x + u * s, y + v * s, x + (u + 1) * s, y + (v + 1) * s, argb);
    }

    private static int shade(int rgb, float k) {
        int r = (int) (((rgb >> 16) & 255) * k), gg = (int) (((rgb >> 8) & 255) * k), b = (int) ((rgb & 255) * k);
        return r << 16 | gg << 8 | b;
    }
}
