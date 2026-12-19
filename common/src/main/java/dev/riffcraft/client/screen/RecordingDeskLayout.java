package dev.riffcraft.client.screen;

import dev.riffcraft.ui.PanelLayout;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 录音台简易版"库乐队"面板的排布（§18，纯计算，方便测试）。面板贴图由 tools/gen_desk.py 的 panel_texture() 生成，
 * 控件位置写在 panels/recording_desk.txt 的 rect 行里；贴图 1 像素 = 1 GUI 像素（控件尺寸按 GUI 像素定：键 12 × 12、
 * 推子 40 × 6、数码管字高 7、音轨行高 14），居中放，上面一行标题（歌名）。
 * <ul>
 * <li>主界面 {@link #MAIN}：走带（回到开头、播放 / 停止、录音 / 停止录音）、三颗灯、BPM / 小节数数码管、节拍器、
 *     吉他输入状态灯、"更多"、关闭、翻页、音轨列表区域。</li>
 * <li>音轨列表：每页 {@link #ROWS} 行，每行 {@link #ROW_PARTS}（rect 名 = 部件名 + 行号）；列表后面一行 add_track"+ 新建音轨"，
 *     点开是小菜单 {@link #ADD_MENU}。</li>
 * <li>"更多"抽屉 {@link #drawer}：见 {@link DeskDrawer}，盖在音轨列表右边；抽屉里的成员 / 歌名 / 唱片信息页 {@link #sheet} 盖住整个列表。</li>
 * </ul>
 * 所有坐标是 GUI 像素。
 */
public record RecordingDeskLayout(int scale, int guiW, int guiH, int panelX, int panelY, int titleY, Rect frame,
                                  Map<String, Rect> controls, Map<String, Rect> drawer, Map<String, Rect> addMenu, Rect sheet) {
    public static final List<String> MAIN = List.of("rew", "play", "rec", "bpm", "bars", "metro", "lamp_input", "led_play", "led_rec",
            "led_amber", "status", "more", "done", "prev", "next", "rows");
    public static final List<String> ROW_PARTS = List.of("head", "name", "meter", "mute", "solo", "fader", "delete");
    /** "+ 新建音轨"的小菜单（J4 在这里加 add_drums）。 */
    public static final List<String> ADD_MENU = List.of("add_rec");
    /** 选中音轨后出现在底栏的站位键：← → ↑ ↓ 挪半格，⟲ ⟳ 转 15°（不在贴图里，由界面画键帽）。 */
    public static final List<String> MOVE_KEYS = List.of("move_left", "move_right", "move_up", "move_down", "rot_ccw", "rot_cw");
    /** 站位键的宽、间距（GUI 像素）。6 个键夹在"新建音轨"和翻页数字之间。 */
    static final int MOVE_KEY_W = 10, MOVE_KEY_GAP = 1;
    /** 每页音轨行数、行高（GUI 像素）。 */
    public static final int ROWS = 6, ROW_H = 14;
    /** 每行电平条的段数。 */
    public static final int METER_SEGMENTS = 8;

    static final int TITLE_H = 11;
    /** 原版最小 GUI 尺寸（Window.calculateScale）。 */
    static final int MIN_GUI_W = 320, MIN_GUI_H = 240;

    /** GUI 像素矩形（x、y 为左上角）。 */
    public record Rect(int x, int y, int w, int h) {
        public int right() { return x + w; }
        public int bottom() { return y + h; }
        public boolean overlaps(Rect o) { return x < o.right() && o.x < right() && y < o.bottom() && o.y < bottom(); }
        public boolean inside(int width, int height) { return x >= 0 && y >= 0 && right() <= width && bottom() <= height; }
        public boolean contains(Rect o) { return o.x >= x && o.y >= y && o.right() <= right() && o.bottom() <= bottom(); }
        public boolean contains(double mx, double my) { return mx >= x && my >= y && mx < right() && my < bottom(); }
        public Rect offset(int dx, int dy) { return new Rect(x + dx, y + dy, w, h); }
    }

    /**
     * 原版 Window.calculateScale 的规则：从 1 往上加，直到等于请求的缩放（0 = 自动，尽量大），或者再大一级 GUI 就小于 320 × 240。
     */
    public static int effectiveScale(int requested, int windowW, int windowH) {
        int i = 1;
        while (i != requested && i < windowW && i < windowH && windowW / (i + 1) >= MIN_GUI_W && windowH / (i + 1) >= MIN_GUI_H) i++;
        return i;
    }

    /** 原版的 GUI 尺寸：物理像素 / 缩放，向上取整。 */
    static int gui(int physical, int scale) { return (physical + scale - 1) / scale; }

    /** width / height：窗口物理像素；guiScale：请求的 GUI 缩放（按 {@link #effectiveScale} 夹）。 */
    public static RecordingDeskLayout compute(PanelLayout p, int width, int height, int guiScale) {
        int gs = effectiveScale(guiScale, width, height);
        return computeGui(p, gui(width, gs), gui(height, gs));
    }

    /** 已知 GUI 尺寸（界面里用 Screen.width / height）。 */
    public static RecordingDeskLayout computeGui(PanelLayout p, int gw, int gh) {
        int s = 1;
        Rect frame = centeredFrame(p, gw, gh, s);
        int panelX = frame.x() + s, panelY = frame.y() + s;
        Map<String, Rect> c = new LinkedHashMap<>();
        for (var e : p.rects().entrySet()) c.put(e.getKey(), tex(e.getValue(), panelX, panelY, s));
        Rect rows = c.get("rows");
        Rect add = c.get("add_track");
        if (add != null) {   // 底栏里"新建音轨"右边：从它右边留 1 像素开始排，右端停在翻页数字（"1/2"）之前
            for (int i = 0; i < MOVE_KEYS.size(); i++) {
                c.put(MOVE_KEYS.get(i), new Rect(add.right() + 1 + i * (MOVE_KEY_W + MOVE_KEY_GAP), add.y(), MOVE_KEY_W, add.h()));
            }
        }
        Map<String, Rect> menu = new LinkedHashMap<>();
        if (add != null) menu.put("add_rec", new Rect(add.x(), add.y() - ROW_H, add.w(), ROW_H));   // 向上弹出，盖住最后一行
        Rect area = rows == null ? new Rect(panelX, panelY, 0, 0) : rows;
        return new RecordingDeskLayout(s, gw, gh, panelX, panelY, frame.y() - TITLE_H, frame, Collections.unmodifiableMap(c),
                DeskDrawer.layout(area), Collections.unmodifiableMap(menu), area);
    }

    /** 面板外框（含 1 像素暗边）加上面的标题行，在 GUI 里居中。 */
    static Rect centeredFrame(PanelLayout p, int gw, int gh, int s) {
        int frameW = (p.cropW() + 2) * s, frameH = (p.cropH() + 2) * s;
        int top = Math.max(0, (gh - TITLE_H - frameH) / 2);
        return new Rect((gw - frameW) / 2, top + TITLE_H, frameW, frameH);
    }

    /** 贴图像素矩形 {x0, y0, x1, y1} → GUI 像素。 */
    static Rect tex(float[] r, int panelX, int panelY, int s) {
        int x0 = panelX + Math.round(r[0] * s), y0 = panelY + Math.round(r[1] * s);
        return new Rect(x0, y0, panelX + Math.round(r[2] * s) - x0, panelY + Math.round(r[3] * s) - y0);
    }

    /** 某个控件的 GUI 矩形（没有时抛异常：布局测试保证都在）。 */
    public Rect get(String name) {
        Rect r = controls.get(name);
        if (r == null) throw new IllegalStateException("recording desk panel has no " + name);
        return r;
    }

    /** 第 row 行（0..ROWS-1）的部件。 */
    public Rect row(String part, int row) { return get(part + row); }
}
