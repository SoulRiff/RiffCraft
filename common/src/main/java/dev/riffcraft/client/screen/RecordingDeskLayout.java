package dev.riffcraft.client.screen;

import dev.riffcraft.ui.PanelLayout;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 录音台面板的排布（纯计算，方便测试）：面板贴图（tools/gen_desk.py 生成，控件位置写在 panels/recording_desk.txt 的
 * rect / knob 行里）按整数倍放大居中，上面一行标题，下面一排原版控件（歌名输入框、导出 WAV、刻录唱片、完成）。
 * "刻录唱片"是 Task 7 临时放在这一排的；Task 13 改版时移进"更多"抽屉（§18）。
 * 所有坐标是 GUI 像素。
 */
public record RecordingDeskLayout(int scale, int panelX, int panelY, int titleY, Rect frame, Map<String, Rect> controls,
                                  Rect popup, int popupRows) {
    /** 面板上的通道条数（每页）。音轨多于这个数时用翻页键。 */
    public static final int STRIPS = 8;
    /** 每条通道条的控件（rect 名 = 这些名字 + 序号 0..7）。 */
    public static final List<String> STRIP_PARTS = List.of("name", "mute", "solo", "fader", "delete");
    /** 面板布局文件里必须有的 rect。strips = 通道条区域（成员弹窗盖在它上面）。 */
    public static final List<String> REQUIRED = List.of("bpm", "bars", "metro", "rew", "stop", "play", "rec", "status",
            "add", "remove", "band", "clear", "prev", "next", "led_metro", "led_play", "led_rec", "strips");
    /** 面板下方那一排原版控件的名字。 */
    public static final Set<String> BELOW = Set.of("name_box", "export", "burn", "done");

    static final int TITLE_H = 11, ROW_GAP = 4, ROW_H = 20, MARGIN = 4;
    /** 四个控件加间隔共 302 像素，放得进原版最小的 320 像素宽 GUI。 */
    static final int NAME_W = 100, EXPORT_W = 80, BURN_W = 64, DONE_W = 46, GAP = 4;
    /** 成员弹窗：标题行高、每行高。 */
    public static final int POPUP_HEADER = 13, POPUP_ROW = 14;

    /** GUI 像素矩形（x、y 为左上角）。 */
    public record Rect(int x, int y, int w, int h) {
        public int right() { return x + w; }
        public int bottom() { return y + h; }
        public boolean overlaps(Rect o) { return x < o.right() && o.x < right() && y < o.bottom() && o.y < bottom(); }
        public boolean inside(int width, int height) { return x >= 0 && y >= 0 && right() <= width && bottom() <= height; }
        public boolean contains(Rect o) { return o.x >= x && o.y >= y && o.right() <= right() && o.bottom() <= bottom(); }
        public boolean contains(double mx, double my) { return mx >= x && my >= y && mx < right() && my < bottom(); }
    }

    /** 面板放大倍数：整数倍，1～3 倍（再大字就显得太小）；原版最小 GUI 320 × 240 时是 2 倍。 */
    static int scaleFor(PanelLayout p, int width, int height) {
        int sw = (width - 2 * MARGIN) / (p.cropW() + 2);
        int sh = (height - TITLE_H - ROW_GAP - ROW_H - 2 * MARGIN) / (p.cropH() + 2);
        return Math.max(1, Math.min(3, Math.min(sw, sh)));
    }

    public static RecordingDeskLayout compute(PanelLayout p, int width, int height) {
        int s = scaleFor(p, width, height);
        int frameW = (p.cropW() + 2) * s, frameH = (p.cropH() + 2) * s;
        int total = TITLE_H + frameH + ROW_GAP + ROW_H;
        int top = Math.max(0, (height - total) / 2);
        int panelX = (width - p.cropW() * s) / 2;
        Rect frame = new Rect(panelX - s, top + TITLE_H, frameW, frameH);
        int panelY = frame.y() + s;

        Map<String, Rect> c = new LinkedHashMap<>();
        for (var e : p.rects().entrySet()) {
            if (e.getKey().equals("strips")) continue;          // 区域，不是控件
            c.put(e.getKey(), tex(e.getValue(), panelX, panelY, s));
        }
        for (PanelLayout.Knob k : p.knobs()) c.put(k.param() == 0 ? "knob_tempo" : "knob_bars", knobBox(k, panelX, panelY, s));

        int rowY = frame.bottom() + ROW_GAP;
        int rowW = NAME_W + GAP + EXPORT_W + GAP + BURN_W + GAP + DONE_W;
        int x = (width - rowW) / 2;
        c.put("name_box", new Rect(x, rowY, NAME_W, ROW_H));
        x += NAME_W + GAP;
        c.put("export", new Rect(x, rowY, EXPORT_W, ROW_H));
        x += EXPORT_W + GAP;
        c.put("burn", new Rect(x, rowY, BURN_W, ROW_H));
        x += BURN_W + GAP;
        c.put("done", new Rect(x, rowY, DONE_W, ROW_H));

        float[] area = p.rects().get("strips");
        Rect popup = area == null ? new Rect(panelX, panelY, 0, 0) : tex(area, panelX, panelY, s);
        int rows = Math.max(0, (popup.h() - POPUP_HEADER - 2) / POPUP_ROW);
        return new RecordingDeskLayout(s, panelX, panelY, top, frame, Collections.unmodifiableMap(c), popup, rows);
    }

    /** 贴图像素矩形 {x0, y0, x1, y1} → GUI 像素。 */
    static Rect tex(float[] r, int panelX, int panelY, int s) {
        int x0 = panelX + Math.round(r[0] * s), y0 = panelY + Math.round(r[1] * s);
        return new Rect(x0, y0, panelX + Math.round(r[2] * s) - x0, panelY + Math.round(r[3] * s) - y0);
    }

    /** 旋钮的点击框（与 PanelKnob 一致：半径外再留 1 像素）。 */
    static Rect knobBox(PanelLayout.Knob k, int panelX, int panelY, int s) {
        int side = (int) ((k.r() + 1) * 2 * s);
        return new Rect(panelX + (int) ((k.u() - k.r() - 1) * s), panelY + (int) ((k.v() - k.r() - 1) * s), side, side);
    }

    /** 某个控件的 GUI 矩形（没有时抛异常：布局测试保证都在）。 */
    public Rect get(String name) {
        Rect r = controls.get(name);
        if (r == null) throw new IllegalStateException("recording desk panel has no " + name);
        return r;
    }
}
