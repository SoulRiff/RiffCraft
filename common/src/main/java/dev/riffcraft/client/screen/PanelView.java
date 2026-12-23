package dev.riffcraft.client.screen;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.ui.KnobMath;
import dev.riffcraft.ui.PanelLayout;
import com.mojang.blaze3d.systems.RenderSystem;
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

    /** 界面共用的几种颜色：卡片底、金色标题、正文、次要文字、窗口玻璃。 */
    public static final int CARD = 0x1B1D22, GOLD = 0xE8C66A, INK = 0xE6E6E0, INK_DIM = 0x8E9098, GLASS = 0x0C0E12;

    private static ResourceLocation texture(String ref) {
        ResourceLocation id = ResourceLocation.parse(ref);
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png");
    }

    public static void drawPanel(GuiGraphics g, PanelLayout p, int x, int y, int s) { drawPanel(g, p, x, y, s, false); }

    /** 面板原点画在 (x, y)。有实物底图时画整台机身（连同它的投影），on = 用"开灯"那一版；没有时画面板贴图加一圈暗边。 */
    public static void drawPanel(GuiGraphics g, PanelLayout p, int x, int y, int s, boolean on) {
        PanelLayout.Gui a = p.gui();
        if (a == null) {
            g.fill(x - s, y - s, x + (p.cropW() + 1) * s, y + (p.cropH() + 1) * s, 0xFF0A0A0A);   // 一圈暗边
            g.blit(textureOf(p), x, y, p.cropW() * s, p.cropH() * s, p.cropX(), p.cropY(), p.cropW(), p.cropH(), p.texW(), p.texH());
            return;
        }
        int x0 = x - a.ox() * s, y0 = y - a.oy() * s, u = on && a.onX() >= 0 ? a.onX() : 0;
        ResourceLocation tex = texture(a.texture());
        RenderSystem.enableBlend();
        for (int k = 2; k >= 1; k--) {       // 投影：同一个轮廓涂黑，往右下错开两层
            g.setColor(0f, 0f, 0f, 0.28f);
            g.blit(tex, x0 + k * s, y0 + (k + 1) * s, a.w() * s, a.h() * s, u, 0, a.w(), a.h(), a.texW(), a.texH());
        }
        g.setColor(1f, 1f, 1f, 1f);
        g.blit(tex, x0, y0, a.w() * s, a.h() * s, u, 0, a.w(), a.h(), a.texW(), a.texH());
        RenderSystem.disableBlend();
    }

    /** 旋钮：有渲染好的帧就按读数取一帧（指针转、高光不转）；悬停时外圈的刻度点亮到当前读数。 */
    public static void drawKnob(GuiGraphics g, PanelLayout p, PanelLayout.Knob k, float value, int x, int y, int s, boolean hover) {
        PanelLayout.Gui a = p == null ? null : p.gui();
        if (a == null || a.count() == 0) {
            drawKnob(g, k, value, x, y, s, hover);
            return;
        }
        int n = KnobMath.frame(value, a.count());
        float size = a.side() * s / (float) a.density();
        int x0 = Math.round(x + k.u() * s - size / 2), y0 = Math.round(y + k.v() * s - size / 2);
        RenderSystem.enableBlend();
        g.blit(texture(a.texture()), x0, y0, Math.round(size), Math.round(size), a.frameX() + n % a.cols() * a.side(),
                a.frameY() + n / a.cols() * a.side(), a.side(), a.side(), a.texW(), a.texH());
        RenderSystem.disableBlend();
        if (!hover) return;
        int lit = Math.round(KnobMath.sanitize(value) * 10);
        for (int i = 0; i <= 10; i++) {
            double b = Math.toRadians(-135 + 27 * i);
            int cx = Math.round((float) (x + (k.u() + Math.sin(b) * (k.r() + 1.6f)) * s)), cy = Math.round((float) (y + (k.v() - Math.cos(b) * (k.r() + 1.6f)) * s));
            int h = Math.max(1, s / 2);
            g.fill(cx - h, cy - h, cx + h, cy + h, i <= lit ? 0xFF000000 | GOLD : 0xC0303238);
        }
    }

    /** 参数卡 / 铭牌条：深色金属底，上沿亮、下沿暗，四角缺一像素，下面一层影子。 */
    public static void card(GuiGraphics g, RecordingDeskLayout.Rect r) {
        g.fill(r.x() + 2, r.y() + 3, r.right() + 2, r.bottom() + 3, 0x48000000);
        g.fill(r.x() + 1, r.y(), r.right() - 1, r.bottom(), 0xFF08080A);
        g.fill(r.x(), r.y() + 1, r.right(), r.bottom() - 1, 0xFF08080A);
        g.fillGradient(r.x() + 1, r.y() + 1, r.right() - 1, r.bottom() - 1, 0xFF000000 | shade(CARD, 1.25f), 0xFF000000 | shade(CARD, 0.85f));
        g.fill(r.x() + 2, r.y() + 1, r.right() - 2, r.y() + 2, 0xFF000000 | shade(CARD, 2f));
        g.fill(r.x() + 1, r.y() + 2, r.x() + 2, r.bottom() - 2, 0xFF000000 | shade(CARD, 1.6f));
    }

    /** 读数条：凹槽 + 亮到 value 的一段（0..1），右端一格更亮。 */
    public static void bar(GuiGraphics g, int x, int y, int w, float value, int rgb) {
        g.fill(x, y, x + w, y + 3, 0xFF08090B);
        g.fill(x, y + 3, x + w, y + 4, 0xFF000000 | shade(CARD, 1.8f));
        int on = Math.round((w - 2) * KnobMath.sanitize(value));
        if (on <= 0) return;
        g.fill(x + 1, y + 1, x + 1 + on, y + 2, 0xFF000000 | rgb);
        g.fill(x + on, y, x + 1 + on, y + 3, 0xFF000000 | shade(rgb, 1.35f));
    }

    /** 键帽：一圈暗缝里凸起的一块，上半略亮，上沿高光、下沿阴影，四角缺一像素。 */
    public static void keyCap(GuiGraphics g, RecordingDeskLayout.Rect r, int rgb) {
        int x0 = r.x(), y0 = r.y(), x1 = r.right(), y1 = r.bottom();
        g.fill(x0 + 1, y0, x1 - 1, y1, 0xFF08080A);
        g.fill(x0, y0 + 1, x1, y1 - 1, 0xFF08080A);
        g.fillGradient(x0 + 1, y0 + 1, x1 - 1, y1 - 1, 0xFF000000 | shade(rgb, 1.12f), 0xFF000000 | shade(rgb, 0.85f));
        g.fill(x0 + 2, y0 + 1, x1 - 2, y0 + 2, 0xFF000000 | shade(rgb, 1.55f));
        g.fill(x0 + 1, y1 - 2, x1 - 1, y1 - 1, 0xFF000000 | shade(rgb, 0.55f));
    }

    /** 物品格：凹进去的一格（18 × 18，物品画在里面 16 × 16）。 */
    public static void slot(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 18, y + 18, 0xFF0A0B0D);
        g.fill(x + 1, y + 17, x + 18, y + 18, 0xFF000000 | shade(CARD, 2.1f));
        g.fill(x + 17, y + 1, x + 18, y + 18, 0xFF000000 | shade(CARD, 2.1f));
        g.fillGradient(x + 1, y + 1, x + 17, y + 17, 0xFF101216, 0xFF1D2026);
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

    static int shade(int rgb, float k) {
        int r = Math.min(255, (int) (((rgb >> 16) & 255) * k)), gg = Math.min(255, (int) (((rgb >> 8) & 255) * k)),
                b = Math.min(255, (int) ((rgb & 255) * k));
        return r << 16 | gg << 8 | b;
    }

    // ───────────── J3 紧凑面板（1 贴图像素 = 1 GUI 像素，直接用 GUI 矩形） ─────────────

    /** 小号数码管一位：4 × 7 GUI 像素，位间距 2。 */
    private static final int SMALL_W = 4, SMALL_H = 7, SMALL_GAP = 2;

    /** 小号七段数码管：在显示窗 win（含 1 像素凹槽）里居中画 digits 位数字，右对齐，不亮的段画暗影；value &lt; 0 全不亮。 */
    /** 小数码管不亮的段：像真的 LED 数码管那样隐约看得见，但明显比亮段暗。 */
    public static final int SEG_GHOST = 0xFF5E2219;

    public static void drawSevenSegSmall(GuiGraphics g, RecordingDeskLayout.Rect win, int digits, int value, int on, int off) {
        int w = digits * SMALL_W + (digits - 1) * SMALL_GAP;
        int x0 = win.x() + (win.w() - w + 1) / 2, y0 = win.y() + (win.h() - SMALL_H + 1) / 2;
        String text = value < 0 ? "" : Integer.toString(value);
        for (int d = 0; d < digits; d++) {
            int idx = text.length() - digits + d;
            int mask = idx >= 0 ? SEGMENTS[text.charAt(idx) - '0'] : 0;
            int x = x0 + d * (SMALL_W + SMALL_GAP);
            for (int seg = 0; seg < 7; seg++) {
                int c = (mask >> seg & 1) != 0 ? on : off;
                switch (seg) {
                    case 0 -> g.fill(x + 1, y0, x + 3, y0 + 1, c);
                    case 1 -> g.fill(x + 3, y0 + 1, x + 4, y0 + 3, c);
                    case 2 -> g.fill(x + 3, y0 + 4, x + 4, y0 + 6, c);
                    case 3 -> g.fill(x + 1, y0 + 6, x + 3, y0 + 7, c);
                    case 4 -> g.fill(x, y0 + 4, x + 1, y0 + 6, c);
                    case 5 -> g.fill(x, y0 + 1, x + 1, y0 + 3, c);
                    default -> g.fill(x + 1, y0 + 3, x + 3, y0 + 4, c);
                }
            }
        }
    }

    /** 指示灯（GUI 矩形）：亮时填亮色并加一圈半透明光晕；灭时什么都不画（灯座的暗色在面板贴图里）。 */
    public static void lamp(GuiGraphics g, RecordingDeskLayout.Rect r, boolean on, int argb) {
        if (!on) return;
        int halo = argb & 0xFFFFFF;                                  // 光晕两层：里浓外淡，不要角
        g.fill(r.x() - 1, r.y() - 1, r.right() + 1, r.bottom() + 1, 0x60000000 | halo);
        g.fill(r.x() - 2, r.y(), r.right() + 2, r.bottom(), 0x28000000 | halo);
        g.fill(r.x(), r.y() - 2, r.right(), r.bottom() + 2, 0x28000000 | halo);
        g.fill(r.x(), r.y(), r.right(), r.bottom(), argb);
        g.fill(r.x(), r.y(), r.x() + 1, r.y() + 1, 0xFFFFFFFF);     // 一点高光
    }

    /** 凸起的像素块（抽屉项、菜单项的底）：上半略亮、下半略暗，上沿高光、下沿阴影，四角缺一像素。 */
    public static void bevel(GuiGraphics g, RecordingDeskLayout.Rect r, int rgb) {
        int x0 = r.x(), y0 = r.y(), x1 = r.right(), y1 = r.bottom();
        g.fillGradient(x0, y0 + 1, x1, y1 - 1, 0xFF000000 | shade(rgb, 1.1f), 0xFF000000 | shade(rgb, 0.86f));
        g.fill(x0 + 1, y0, x1 - 1, y0 + 1, 0xFF000000 | shade(rgb, 1.5f));
        g.fill(x0, y0 + 1, x0 + 1, y1 - 1, 0xFF000000 | shade(rgb, 1.2f));
        g.fill(x1 - 1, y0 + 1, x1, y1 - 1, 0xFF000000 | shade(rgb, 0.65f));
        g.fill(x0 + 1, y1 - 1, x1 - 1, y1, 0xFF000000 | shade(rgb, 0.5f));
    }

    /** 凹进去的显示窗（输入框、列表）：深色玻璃 + 上左暗、下右亮的 1 像素边。 */
    public static void well(GuiGraphics g, RecordingDeskLayout.Rect r, int glass, int face) {
        g.fill(r.x(), r.y(), r.right(), r.bottom(), 0xFF000000 | glass);
        int lo = 0xFF000000 | shade(face, 0.45f), hi = 0xFF000000 | shade(face, 1.3f);
        g.fill(r.x(), r.y(), r.right(), r.y() + 1, lo);
        g.fill(r.x(), r.y(), r.x() + 1, r.bottom(), lo);
        g.fill(r.x(), r.bottom() - 1, r.right(), r.bottom(), hi);
        g.fill(r.right() - 1, r.y(), r.right(), r.bottom(), hi);
    }
}
