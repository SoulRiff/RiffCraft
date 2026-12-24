package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.ui.PanelLayout;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 刻录机面板的排布（纯计算，方便测试）。面板贴图由 tools/gen_lathe.py 的 panel() 生成，控件位置写在 panels/disc_burner.txt 里；
 * 和录音台同一套紧凑像素风格，贴图 1 像素 = 1 GUI 像素，居中放，上面一行标题。导出和导入在同一块面板上：
 * <ul>
 * <li>顶部：GROOVEWELL GL-70 铭牌、关闭键；状态液晶窗 status。</li>
 * <li>左：绿色液晶的文件列表 list（riffcraft/songs 里的 .riffsong，每行文件名 + 大小，过大的标红）。</li>
 * <li>右：主手唱片窗 disc、16 个标签颜色色块 swatch0..15（§19）、选中文件的信息 info、问题列表 problems（琥珀色字）。</li>
 * <li>底部：10 颗进度灯 progress + 百分比数码管 percent；"导出""导入"两个实物按键。</li>
 * </ul>
 * 所有坐标是 GUI 像素。
 */
public record DiscBurnerLayout(int scale, int guiW, int guiH, int panelX, int panelY, int titleY, Rect frame, Map<String, Rect> controls) {
    /** 标签颜色色块数（16 种染料，DyeColor 顺序，rect 名 swatch0..15）。 */
    public static final int SWATCHES = 16;
    /** 进度灯颗数。 */
    public static final int LEDS = 10;
    /** 面板布局文件里必须有的 rect。 */
    public static final List<String> REQUIRED = List.of("list", "info", "problems", "progress", "percent", "export", "import", "status",
            "disc", "done");
    /** 文件列表行高、列表上下内边距；信息 / 问题列表的行高。 */
    public static final int ROW_H = 10, LIST_PAD = 2, LINE_H = 10;

    public static DiscBurnerLayout compute(PanelLayout p, int width, int height, int guiScale) {
        int gs = RecordingDeskLayout.effectiveScale(guiScale, width, height);
        return computeGui(p, RecordingDeskLayout.gui(width, gs), RecordingDeskLayout.gui(height, gs));
    }

    public static DiscBurnerLayout computeGui(PanelLayout p, int gw, int gh) {
        int s = 1;
        Rect frame = RecordingDeskLayout.centeredFrame(p, gw, gh, s);
        int panelX = frame.x() + s, panelY = frame.y() + s;
        Map<String, Rect> c = new LinkedHashMap<>();
        for (var e : p.rects().entrySet()) c.put(e.getKey(), RecordingDeskLayout.tex(e.getValue(), panelX, panelY, s));
        return new DiscBurnerLayout(s, gw, gh, panelX, panelY, frame.y() - RecordingDeskLayout.TITLE_H, frame, Collections.unmodifiableMap(c));
    }

    public Rect get(String name) {
        Rect r = controls.get(name);
        if (r == null) throw new IllegalStateException("disc burner panel has no " + name);
        return r;
    }

    /** 文件列表第一行的 y。 */
    public int listTop() { return get("list").y() + LIST_PAD; }

    /** 文件列表能显示几行。 */
    public int rows() { return Math.max(0, (get("list").h() - 2 * LIST_PAD) / ROW_H); }

    /** 问题列表能显示几行。 */
    public int problemLines() { return Math.max(0, (get("problems").h() - 2) / LINE_H); }

    /** 鼠标所在的行号（相对于可见的第一行）；不在列表里为 -1。 */
    public int rowAt(double mx, double my) {
        Rect list = get("list");
        if (!list.contains(mx, my) || my < listTop()) return -1;
        int r = (int) ((my - listTop()) / ROW_H);
        return r < rows() ? r : -1;
    }

    /** 进度 0..1 → 亮几颗灯（向上取整：有进度就至少亮一颗）；没有进度（&lt; 0）全灭。 */
    public static int litLeds(float progress) {
        if (!(progress > 0f)) return 0;
        return Math.min(LEDS, (int) Math.ceil(progress * LEDS - 1e-4));
    }
}
