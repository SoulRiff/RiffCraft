package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.ui.PanelLayout;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 录音台面板在 GUI 缩放 1 / 2 / 3 下：控件不重叠、不出窗口（写法同 AudioScreenLayoutTest）。
 * 用 tools/gen_desk.py 生成的真实面板布局文件。
 */
class RecordingDeskLayoutTest {
    /** 常见窗口（物理像素）。 */
    static final int[][] WINDOWS = {{854, 480}, {1280, 720}, {1366, 768}, {1920, 1080}, {2560, 1440}};

    static PanelLayout panel() throws IOException {
        try (InputStream in = RecordingDeskLayoutTest.class.getResourceAsStream("/assets/riffcraft/panels/recording_desk.txt")) {
            assertNotNull(in, "generated panel layout missing (run tools/gen_gear.py)");
            PanelLayout p = PanelLayout.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            assertNotNull(p);
            return p;
        }
    }

    /** 原版的 GUI 尺寸：物理像素 / 缩放，向上取整。 */
    static int gui(int physical, int scale) { return (physical + scale - 1) / scale; }

    /** 原版不允许 GUI 小于 320 × 240（Window.calculateScale 会把缩放降下来），这种组合跳过。 */
    static List<int[]> guiSizes() {
        List<int[]> out = new ArrayList<>();
        for (int[] w : WINDOWS) for (int s = 1; s <= 3; s++) {
            int gw = gui(w[0], s), gh = gui(w[1], s);
            if (gw >= 320 && gh >= 240) out.add(new int[]{gw, gh, s});
        }
        out.add(new int[]{320, 240, 0});
        return out;
    }

    @Test
    void panelHasEveryControl() throws IOException {
        Map<String, float[]> r = panel().rects();
        for (String n : RecordingDeskLayout.REQUIRED) assertTrue(r.containsKey(n), "missing rect " + n);
        for (int i = 0; i < RecordingDeskLayout.STRIPS; i++) {
            for (String n : RecordingDeskLayout.STRIP_PARTS) assertTrue(r.containsKey(n + i), "missing rect " + n + i);
        }
        assertEquals(2, panel().knobs().size(), "tempo + bars knobs");
    }

    @Test
    void controlsNeverOverlapAtGuiScales123() throws IOException {
        PanelLayout p = panel();
        for (int[] g : guiSizes()) {
            RecordingDeskLayout l = RecordingDeskLayout.compute(p, g[0], g[1]);
            List<Map.Entry<String, Rect>> all = new ArrayList<>(l.controls().entrySet());
            for (int i = 0; i < all.size(); i++) {
                for (int j = i + 1; j < all.size(); j++) {
                    var a = all.get(i);
                    var b = all.get(j);
                    assertFalse(a.getValue().overlaps(b.getValue()),
                            "gui " + g[0] + "x" + g[1] + " (scale " + g[2] + "): " + a.getKey() + " overlaps " + b.getKey());
                }
            }
        }
    }

    @Test
    void everythingInsideTheWindow() throws IOException {
        PanelLayout p = panel();
        for (int[] g : guiSizes()) {
            String at = "gui " + g[0] + "x" + g[1] + " (scale " + g[2] + ")";
            RecordingDeskLayout l = RecordingDeskLayout.compute(p, g[0], g[1]);
            assertTrue(l.frame().inside(g[0], g[1]), at + " panel frame " + l.frame());
            for (var e : l.controls().entrySet()) assertTrue(e.getValue().inside(g[0], g[1]), at + " " + e.getKey() + " " + e.getValue());
            assertTrue(l.titleY() >= 0, at);
            assertTrue(l.titleY() + 9 <= l.frame().y(), at + " title runs into the panel");
            assertTrue(l.frame().contains(l.popup()), at + " popup sits on the panel");
            // 面板上的控件都在面板里；面板下方那一排在面板下面
            for (var e : l.controls().entrySet()) {
                if (RecordingDeskLayout.BELOW.contains(e.getKey())) assertTrue(e.getValue().y() >= l.frame().bottom(), at + " " + e.getKey());
                else assertTrue(l.frame().contains(e.getValue()), at + " " + e.getKey() + " off the panel");
            }
        }
    }

    @Test
    void textWindowsFitTheFontAtEveryScale() throws IOException {
        PanelLayout p = panel();
        for (int[] g : guiSizes()) {
            RecordingDeskLayout l = RecordingDeskLayout.compute(p, g[0], g[1]);
            assertTrue(l.scale() >= 2, "panel scale " + l.scale() + " at " + g[0] + "x" + g[1]);
            for (String n : new String[]{"status", "band", "name0"}) {
                assertTrue(l.controls().get(n).h() >= 11, n + " too short for a 9-px font at " + g[0] + "x" + g[1]);
            }
            assertTrue(l.popupRows() >= 4, "member popup shows at least 4 rows at " + g[0] + "x" + g[1]);
        }
    }

    @Test
    void burnKeyInTheRowBelowAtEveryScale() throws IOException {
        // Task 7 先把"刻录"键临时放在面板下方那一排；Task 13 改版时移进"更多"抽屉（§18）
        assertTrue(RecordingDeskLayout.BELOW.contains("burn"));
        PanelLayout p = panel();
        for (int[] g : guiSizes()) {
            RecordingDeskLayout l = RecordingDeskLayout.compute(p, g[0], g[1]);
            Rect burn = l.get("burn");
            assertTrue(burn.w() >= 40 && burn.h() == l.get("done").h(), "gui " + g[0] + "x" + g[1] + " burn " + burn);
            assertEquals(l.get("export").y(), burn.y(), "same row as export");
        }
    }
}
