package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 刻录机"导入"页的排布：在 GUI 缩放 1 / 2 / 3（最小 320 × 240）下，控件不重叠、不出窗口，文件列表至少 6 行。 */
class DiscImportLayoutTest {
    @Test
    void everythingInsideTheWindowAndNothingOverlaps() {
        for (int[] g : RecordingDeskLayoutTest.guiSizes()) {
            String at = "gui " + g[0] + "x" + g[1] + " (scale " + g[2] + ")";
            DiscImportLayout l = DiscImportLayout.compute(g[0], g[1]);
            List<Rect> all = new ArrayList<>(List.of(l.list(), l.problems(), l.status(), l.progress(), l.start(), l.back()));
            for (Rect r : all) assertTrue(r.inside(g[0], g[1]), at + " " + r);
            assertTrue(l.titleY() >= 0, at);
            for (int i = 0; i < all.size(); i++) {
                for (int j = i + 1; j < all.size(); j++) assertFalse(all.get(i).overlaps(all.get(j)), at + " " + all.get(i) + " / " + all.get(j));
            }
            assertTrue(l.rows() >= 6, at + " rows " + l.rows());
            assertTrue(l.list().h() >= l.rows() * DiscImportLayout.ROW_H, at);
            assertTrue(l.problemLines() >= 3, at);
        }
    }

    @Test
    void rowAtMapsMouseToRowIndex() {
        DiscImportLayout l = DiscImportLayout.compute(320, 240);
        Rect list = l.list();
        assertEquals(0, l.rowAt(list.x() + 2, list.y() + 1));
        assertEquals(1, l.rowAt(list.x() + 2, list.y() + DiscImportLayout.ROW_H + 1));
        assertEquals(-1, l.rowAt(list.x() - 1, list.y() + 1));
        assertEquals(-1, l.rowAt(list.x() + 2, list.y() - 1));
        assertEquals(-1, l.rowAt(list.x() + 2, list.y() + l.rows() * DiscImportLayout.ROW_H));
    }
}
