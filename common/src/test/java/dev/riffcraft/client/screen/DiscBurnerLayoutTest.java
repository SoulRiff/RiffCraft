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

/** 刻录机面板（导出、导入在同一块面板上）：四种窗口 × GUI 缩放 1–4 下控件都在、不重叠、在面板里。用 tools/gen_lathe.py 生成的布局。 */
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
    void allControlsFitAtEveryScale() throws IOException {
        PanelLayout p = panel();
        for (int[] w : RecordingDeskLayoutTest.WINDOWS) {
            for (int s = 1; s <= 4; s++) {
                DiscBurnerLayout l = DiscBurnerLayout.compute(p, w[0], w[1], s);
                String at = "gui " + l.guiW() + "x" + l.guiH();
                assertTrue(l.frame().inside(l.guiW(), l.guiH()), at + " frame " + l.frame());
                assertTrue(l.titleY() >= 0 && l.titleY() + 9 <= l.frame().y(), at + " title");
                for (String n : List.of("list", "info", "problems", "progress", "percent", "export", "import", "status", "disc", "done")) {
                    assertTrue(l.controls().containsKey(n), at + " missing " + n);
                }
                for (int i = 0; i < DiscBurnerLayout.SWATCHES; i++) assertTrue(l.controls().containsKey("swatch" + i), at + " swatch" + i);
                List<Map.Entry<String, Rect>> all = new ArrayList<>(l.controls().entrySet());
                for (int i = 0; i < all.size(); i++) {
                    assertTrue(l.frame().contains(all.get(i).getValue()), at + " " + all.get(i).getKey() + " off the panel");
                    for (int j = i + 1; j < all.size(); j++) {
                        assertFalse(all.get(i).getValue().overlaps(all.get(j).getValue()),
                                at + ": " + all.get(i).getKey() + " overlaps " + all.get(j).getKey());
                    }
                }
                assertTrue(l.rows() >= 6, at + " file list rows " + l.rows());
                assertTrue(l.problemLines() >= 2, at + " problem lines");
            }
        }
    }

    @Test
    void rowAtMapsMouseToRowIndex() throws IOException {
        DiscBurnerLayout l = DiscBurnerLayout.compute(panel(), 854, 480, 2);
        Rect list = l.get("list");
        int y0 = l.listTop();
        assertEquals(0, l.rowAt(list.x() + 3, y0 + 1));
        assertEquals(1, l.rowAt(list.x() + 3, y0 + DiscBurnerLayout.ROW_H + 1));
        assertEquals(-1, l.rowAt(list.x() - 1, y0 + 1));
        assertEquals(-1, l.rowAt(list.x() + 3, y0 + l.rows() * DiscBurnerLayout.ROW_H));
    }

    @Test
    void tenProgressLeds() {
        assertEquals(0, DiscBurnerLayout.litLeds(-1f));
        assertEquals(0, DiscBurnerLayout.litLeds(0f));
        assertEquals(1, DiscBurnerLayout.litLeds(0.01f));
        assertEquals(5, DiscBurnerLayout.litLeds(0.5f));
        assertEquals(10, DiscBurnerLayout.litLeds(1f));
        assertEquals(10, DiscBurnerLayout.LEDS);
    }
}
