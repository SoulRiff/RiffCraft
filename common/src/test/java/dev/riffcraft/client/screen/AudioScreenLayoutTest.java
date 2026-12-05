package dev.riffcraft.client.screen;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AudioScreenLayoutTest {
    private static final int[] HEIGHTS = {240, 280, 314, 360};

    @Test
    void rowsNeverOverlapAtAnyHeight() {
        for (int h : HEIGHTS) for (boolean w : new boolean[]{false, true}) for (int warn = 3; warn <= 5; warn++) {
            List<int[]> bands = AudioScreenLayout.compute(h, warn, w).bands();
            for (int i = 1; i < bands.size(); i++) {
                int[] p = bands.get(i - 1), c = bands.get(i);
                assertTrue(c[0] >= p[0] + p[1], "h=" + h + " wasapi=" + w + " warn=" + warn + " row " + i + " overlaps");
            }
        }
    }

    @Test
    void bottomButtonsFitAtNormalHeights() {
        // 314 和 360：不管有没有 WASAPI 两行，Test / Done 都在窗口里（警告框 3～4 行）
        for (int h : new int[]{314, 360}) for (boolean w : new boolean[]{false, true}) for (int warn = 3; warn <= 4; warn++) {
            AudioScreenLayout l = AudioScreenLayout.compute(h, warn, w);
            assertTrue(l.bottom() <= h, "h=" + h + " wasapi=" + w + " warn=" + warn + " bottom=" + l.bottom());
        }
    }

    @Test
    void wasapiRowsCostExtraHeightSoCompactStartsLater() {
        assertFalse(AudioScreenLayout.compute(314, 4, false).compact());
        assertTrue(AudioScreenLayout.compute(314, 4, true).compact());
        assertTrue(AudioScreenLayout.compute(348, 4, true).compact());
        assertFalse(AudioScreenLayout.compute(349, 4, true).compact());
        AudioScreenLayout c = AudioScreenLayout.compute(314, 4, true);
        assertEquals(2, c.rowCap());
        assertEquals(-1, c.statusY());   // 紧凑：状态行不占控件的位置
        assertTrue(c.exclusiveY() > c.chanY());
    }

    @Test
    void tinyWindowsUseTheMostCompactLayout() {
        for (int h : new int[]{240, 280}) {
            assertEquals(2, AudioScreenLayout.compute(h, 4, false).rowCap());
            assertEquals(2, AudioScreenLayout.compute(h, 4, true).rowCap());
        }
    }

    @Test
    void withoutWasapiTheLayoutIsTheOldOne() {
        AudioScreenLayout l = AudioScreenLayout.compute(360, 4, false);
        assertEquals(-1, l.exclusiveY());
        assertEquals(-1, l.statusY());
        assertEquals(l.chanY() + 24, l.levelY());
        assertEquals(4, l.rowCap());
    }
}
