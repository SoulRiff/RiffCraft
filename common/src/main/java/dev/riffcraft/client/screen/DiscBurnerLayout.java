package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.ui.PanelLayout;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 刻录机面板的排布（纯计算，方便测试）：面板贴图（tools/gen_lathe.py 生成，控件位置写在 panels/disc_burner.txt 的 rect 行里）
 * 按整数倍放大居中，上面一行标题，下面并排"导入…"和"完成"两个键（导入页见 {@link DiscImportLayout}）。本任务只放导出键、唱片窗、状态窗、进度条和 16 个标签颜色色块（§19）；
 * 外观在 Task 13 打磨。所有坐标是 GUI 像素。
 */
public record DiscBurnerLayout(int scale, int panelX, int panelY, int titleY, Rect frame, Map<String, Rect> controls) {
    /** 标签颜色色块数（16 种染料，DyeColor 顺序，rect 名 swatch0..15）。 */
    public static final int SWATCHES = 16;
    /** 面板布局文件里必须有的 rect。 */
    public static final List<String> REQUIRED = List.of("export", "disc", "status", "progress");

    static final int TITLE_H = 11, ROW_GAP = 4, ROW_H = 20, MARGIN = 4, DONE_W = 80;

    /** 面板放大倍数：整数倍，1～3 倍；原版最小 GUI 320 × 240 时是 2 倍。 */
    static int scaleFor(PanelLayout p, int width, int height) {
        int sw = (width - 2 * MARGIN) / (p.cropW() + 2);
        int sh = (height - TITLE_H - ROW_GAP - ROW_H - 2 * MARGIN) / (p.cropH() + 2);
        return Math.max(1, Math.min(3, Math.min(sw, sh)));
    }

    public static DiscBurnerLayout compute(PanelLayout p, int width, int height) {
        int s = scaleFor(p, width, height);
        int frameW = (p.cropW() + 2) * s, frameH = (p.cropH() + 2) * s;
        int total = TITLE_H + frameH + ROW_GAP + ROW_H;
        int top = Math.max(0, (height - total) / 2);
        int panelX = (width - p.cropW() * s) / 2;
        Rect frame = new Rect(panelX - s, top + TITLE_H, frameW, frameH);
        int panelY = frame.y() + s;
        Map<String, Rect> c = new LinkedHashMap<>();
        for (var e : p.rects().entrySet()) c.put(e.getKey(), RecordingDeskLayout.tex(e.getValue(), panelX, panelY, s));
        Rect done = new Rect((width - DONE_W) / 2 + (DONE_W + ROW_GAP) / 2, frame.bottom() + ROW_GAP, DONE_W, ROW_H);
        c.put("import", new Rect(done.x() - ROW_GAP - DONE_W, done.y(), DONE_W, ROW_H));   // "导入…"：换到导入页（{@link DiscImportLayout}）
        c.put("done", done);
        return new DiscBurnerLayout(s, panelX, panelY, top, frame, Collections.unmodifiableMap(c));
    }

    /** 某个控件的 GUI 矩形（没有时抛异常：布局测试保证都在）。 */
    public Rect get(String name) {
        Rect r = controls.get(name);
        if (r == null) throw new IllegalStateException("disc burner panel has no " + name);
        return r;
    }
}
