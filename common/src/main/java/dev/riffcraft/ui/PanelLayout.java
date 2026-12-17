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
                          float[] footswitch, float[] led, float[] screen, Map<String, float[]> rects, int texW, int texH) {

    /** 一个旋钮：中心 (u, v)、半径、对应的参数下标、名字键（null = 用设备自己的旋钮名）、帽色/指针色/刻度色（RGB）。 */
    public record Knob(float u, float v, float r, int param, String name, int cap, int pointer, int tick) {}

    /** 解析失败（缺贴图/裁剪、数字坏了）返回 null，界面退回旧样式。 */
    public static PanelLayout parse(String text) {
        try {
            String tex = null;
            int[] crop = null;
            int texW = 128, texH = 128;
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
                    default -> { }
                }
            }
            if (tex == null || crop == null || texW < 1 || texH < 1) return null;
            return new PanelLayout(tex, crop[0], crop[1], crop[2], crop[3], List.copyOf(knobs), sw, led, scr,
                    java.util.Collections.unmodifiableMap(rects), texW, texH);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static float[] floats(String[] t) {
        return new float[]{Float.parseFloat(t[1]), Float.parseFloat(t[2]), Float.parseFloat(t[3]), Float.parseFloat(t[4])};
    }
}
