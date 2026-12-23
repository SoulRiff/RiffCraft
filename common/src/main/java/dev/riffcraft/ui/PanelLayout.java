package dev.riffcraft.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 设备面板布局（由 tools/gen_gear.py 写到 assets/riffcraft/panels/<设备id>.txt）。
 * 坐标单位：贴图像素（细节层，128×128 贴图）。纯数据 + 解析，可单元测试。
 * rects：具名矩形 {x0, y0, x1, y1}（按键、显示窗等；录音台这类多控件面板用，按文件里的顺序）。
 * texW / texH：贴图本身的像素尺寸（{@code texsize} 行；没有时是设备贴图的 128 × 128）。J3 的界面面板（录音台、刻录机）
 * 是 1 贴图像素 = 1 GUI 像素的独立贴图，比 128 大。
 */
public record PanelLayout(String texture, int cropX, int cropY, int cropW, int cropH, List<Knob> knobs,
                          float[] footswitch, float[] led, float[] screen, Map<String, float[]> rects, int texW, int texH, Gui gui) {

    /** 一个旋钮：中心 (u, v)、半径、对应的参数下标、名字键（null = 用设备自己的旋钮名）、帽色/指针色/刻度色（RGB）。 */
    public record Knob(float u, float v, float r, int param, String name, int cap, int pointer, int tick) {}

    /**
     * 实物底图（tools/gen_gui_panels.py 从模型渲染，可以没有）：贴图 id 和尺寸、底图宽高、面板 crop 原点在底图里的位置、
     * "开灯"版的 x（−1 = 只有一版）；旋钮帧条（−135° 到 +135°）的位置、每格边长、每行几格、总数（0 = 没有）、像素密度（底图的几倍）。
     */
    public record Gui(String texture, int texW, int texH, int w, int h, int ox, int oy, int onX,
                      int frameX, int frameY, int side, int cols, int count, int density) {}

    /** 界面上要占的贴图像素宽、高（有实物底图时是整个机身，否则是面板裁剪）。 */
    public int viewW() { return gui != null ? gui.w() : cropW; }
    public int viewH() { return gui != null ? gui.h() : cropH; }
    /** 面板原点在这块区域里的位置（贴图像素）。 */
    public int viewX() { return gui != null ? gui.ox() : 0; }
    public int viewY() { return gui != null ? gui.oy() : 0; }

    /** 解析失败（缺贴图/裁剪、数字坏了）返回 null，界面退回旧样式。 */
    public static PanelLayout parse(String text) {
        try {
            String tex = null;
            int[] crop = null;
            int texW = 128, texH = 128;
            String[] gui = null, frames = null;
            List<Knob> knobs = new ArrayList<>();
            float[] sw = null, led = null, scr = null;
            Map<String, float[]> rects = new LinkedHashMap<>();
            for (String line : text.split("\n")) {
                String[] t = line.trim().split("\\s+");
                if (t.length == 0 || t[0].isEmpty()) continue;
                switch (t[0]) {
                    case "texture" -> tex = t[1];
                    case "texsize" -> {
                        texW = Integer.parseInt(t[1]);
                        texH = Integer.parseInt(t[2]);
                    }
                    case "crop" -> crop = new int[]{Integer.parseInt(t[1]), Integer.parseInt(t[2]), Integer.parseInt(t[3]), Integer.parseInt(t[4])};
                    case "knob" -> knobs.add(new Knob(Float.parseFloat(t[1]), Float.parseFloat(t[2]), Float.parseFloat(t[3]),
                            Integer.parseInt(t[4]), "-".equals(t[5]) ? null : t[5],
                            Integer.parseInt(t[6], 16), Integer.parseInt(t[7], 16), Integer.parseInt(t[8], 16)));
                    case "switch" -> sw = floats(t);
                    case "led" -> led = floats(t);
                    case "screen" -> scr = floats(t);
                    case "rect" -> rects.put(t[1], new float[]{Float.parseFloat(t[2]), Float.parseFloat(t[3]),
                            Float.parseFloat(t[4]), Float.parseFloat(t[5])});
                    case "gui" -> gui = t;
                    case "frames" -> frames = t;
                    default -> { }
                }
            }
            if (tex == null || crop == null || texW < 1 || texH < 1) return null;
            return new PanelLayout(tex, crop[0], crop[1], crop[2], crop[3], List.copyOf(knobs), sw, led, scr,
                    java.util.Collections.unmodifiableMap(rects), texW, texH, gui(gui, frames));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Gui gui(String[] g, String[] f) {
        if (g == null) return null;
        int[] v = ints(g, 2, 7), k = f == null ? new int[6] : ints(f, 1, 6);
        if (v[0] < 1 || v[1] < 1 || (f != null && (k[2] < 1 || k[3] < 1 || k[4] < 2 || k[5] < 1))) throw new IllegalArgumentException("gui");
        return new Gui(g[1], v[0], v[1], v[2], v[3], v[4], v[5], v[6], k[0], k[1], k[2], k[3], k[4], k[5]);
    }

    private static int[] ints(String[] t, int from, int n) {
        int[] out = new int[n];
        for (int i = 0; i < n && from + i < t.length; i++) out[i] = Integer.parseInt(t[from + i]);
        return out;
    }

    private static float[] floats(String[] t) {
        return new float[]{Float.parseFloat(t[1]), Float.parseFloat(t[2]), Float.parseFloat(t[3]), Float.parseFloat(t[4])};
    }
}
