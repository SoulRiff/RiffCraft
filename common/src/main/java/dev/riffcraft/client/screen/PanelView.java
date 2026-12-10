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

    /** 指示灯（任意颜色，argb 为亮时颜色；灭时是它的暗色）。led = 贴图像素 {x0, y0, x1, y1}。 */
    public static void drawLed(GuiGraphics g, float[] led, boolean on, int argb, int x, int y, int s) {
        if (led == null) return;
        int x0 = x + (int) (led[0] * s), y0 = y + (int) (led[1] * s), x1 = x + (int) (led[2] * s), y1 = y + (int) (led[3] * s);
        g.fill(x0, y0, x1, y1, on ? argb : 0xFF000000 | shade(argb & 0xFFFFFF, 0.3f));
        if (on) g.fill(x0 - s, y0 - s, x1 + s, y1 + s, 0x40000000 | (argb & 0xFFFFFF));
    }

    /** 七段数码管每一位亮哪几段（位 0..6 = a b c d e f g）。 */
    private static final int[] SEGMENTS = {0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F};
    /** 一位数字 5 × 9 贴图像素，位间距 2。 */
    private static final int DIGIT_W = 5, DIGIT_H = 9, DIGIT_GAP = 2;

    /**
     * 七段数码管：在贴图像素矩形 win（显示窗外沿，含 1 像素凹槽）里右对齐画 digits 位数字，
     * 不亮的段画成暗影（真数码管的"8"底影）。value < 0 时全部不亮。
     */
    public static void drawSevenSeg(GuiGraphics g, float[] win, int digits, int value, int on, int off, int x, int y, int s) {
        int innerW = (int) (win[2] - win[0]) - 2, innerH = (int) (win[3] - win[1]) - 2;
        int w = digits * DIGIT_W + (digits - 1) * DIGIT_GAP;
        int u0 = (int) win[0] + 1 + (innerW - w + 1) / 2, v0 = (int) win[1] + 1 + (innerH - DIGIT_H + 1) / 2;
        String text = value < 0 ? "" : Integer.toString(value);
        for (int d = 0; d < digits; d++) {
            int idx = text.length() - digits + d;          // 右对齐：前面不足的位只画底影
            int mask = idx >= 0 ? SEGMENTS[text.charAt(idx) - '0'] : 0;
            int u = u0 + d * (DIGIT_W + DIGIT_GAP);
            for (int seg = 0; seg < 7; seg++) segment(g, x, y, s, u, v0, seg, (mask >> seg & 1) != 0 ? on : off);
        }
    }

    private static void segment(GuiGraphics g, int x, int y, int s, int u, int v, int seg, int argb) {
        switch (seg) {
            case 0 -> span(g, x, y, s, u + 1, v, 3, 1, argb);                  // a
            case 1 -> span(g, x, y, s, u + 4, v + 1, 1, 3, argb);              // b
            case 2 -> span(g, x, y, s, u + 4, v + 5, 1, 3, argb);              // c
            case 3 -> span(g, x, y, s, u + 1, v + 8, 3, 1, argb);              // d
            case 4 -> span(g, x, y, s, u, v + 5, 1, 3, argb);                  // e
            case 5 -> span(g, x, y, s, u, v + 1, 1, 3, argb);                  // f
            default -> span(g, x, y, s, u + 1, v + 4, 3, 1, argb);             // g
        }
    }

    private static void span(GuiGraphics g, int x, int y, int s, int u, int v, int w, int h, int argb) {
        g.fill(x + u * s, y + v * s, x + (u + w) * s, y + (v + h) * s, argb);
    }

    private static void cell(GuiGraphics g, int x, int y, int s, int u, int v, int argb) {
        g.fill(x + u * s, y + v * s, x + (u + 1) * s, y + (v + 1) * s, argb);
    }

    private static int shade(int rgb, float k) {
        int r = (int) (((rgb >> 16) & 255) * k), gg = (int) (((rgb >> 8) & 255) * k), b = (int) ((rgb & 255) * k);
        return r << 16 | gg << 8 | b;
    }
}
