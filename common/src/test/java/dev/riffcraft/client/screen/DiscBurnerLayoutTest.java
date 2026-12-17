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

/** 刻录机面板在 GUI 缩放 1 / 2 / 3 下：控件不重叠、不出窗口（同 RecordingDeskLayoutTest）。用 tools/gen_lathe.py 生成的布局。 */
class DiscBurnerLayoutTest {
    static PanelLayout panel() throws IOException {
        try (InputStream in = DiscBurnerLayoutTest.class.getResourceAsStream("/assets/riffcraft/panels/disc_burner.txt")) {
            assertNotNull(in, "generated panel layout missing (run tools/gen_gear.py)");
            PanelLayout p = PanelLayout.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            assertNotNull(p);
            return p;
        }
    }

    @Test
    void panelHasEveryControl() throws IOException {
        Map<String, float[]> r = panel().rects();
        for (String n : DiscBurnerLayout.REQUIRED) assertTrue(r.containsKey(n), "missing rect " + n);
        for (int i = 0; i < DiscBurnerLayout.SWATCHES; i++) assertTrue(r.containsKey("swatch" + i), "missing swatch" + i);
    }

    @Test
    void controlsNeverOverlapAtGuiScales123() throws IOException {
        PanelLayout p = panel();
        for (int[] g : RecordingDeskLayoutTest.guiSizes()) {
            DiscBurnerLayout l = DiscBurnerLayout.compute(p, g[0], g[1]);
            List<Map.Entry<String, Rect>> all = new ArrayList<>(l.controls().entrySet());
            for (int i = 0; i < all.size(); i++) {
                for (int j = i + 1; j < all.size(); j++) {
                    assertFalse(all.get(i).getValue().overlaps(all.get(j).getValue()),
                            "gui " + g[0] + "x" + g[1] + ": " + all.get(i).getKey() + " overlaps " + all.get(j).getKey());
                }
            }
        }
    }

    @Test
    void everythingInsideTheWindow() throws IOException {
        PanelLayout p = panel();
        for (int[] g : RecordingDeskLayoutTest.guiSizes()) {
            String at = "gui " + g[0] + "x" + g[1] + " (scale " + g[2] + ")";
            DiscBurnerLayout l = DiscBurnerLayout.compute(p, g[0], g[1]);
            assertTrue(l.frame().inside(g[0], g[1]), at + " frame " + l.frame());
            assertTrue(l.titleY() >= 0, at);
            for (var e : l.controls().entrySet()) {
                assertTrue(e.getValue().inside(g[0], g[1]), at + " " + e.getKey() + " " + e.getValue());
                if (!e.getKey().equals("done") && !e.getKey().equals("import")) assertTrue(l.frame().contains(e.getValue()), at + " " + e.getKey() + " inside the panel");
            }
            assertTrue(l.get("done").y() >= l.frame().bottom(), at + " done below the panel");
            assertTrue(l.get("import").y() >= l.frame().bottom(), at + " import below the panel");
        }
    }
}
