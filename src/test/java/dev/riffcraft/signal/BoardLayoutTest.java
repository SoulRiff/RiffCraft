package dev.riffcraft.signal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BoardLayoutTest {
    @Test void slotCounts() {
        assertEquals(3, BoardLayout.slots(BoardSize.SMALL).length);
        assertEquals(6, BoardLayout.slots(BoardSize.MEDIUM).length);
        assertEquals(10, BoardLayout.slots(BoardSize.LARGE).length);
    }

    @Test void slotZeroNearInputAndSpacing() {
        for (BoardSize s : BoardSize.values()) {
            double[][] sl = BoardLayout.slots(s);
            assertTrue(sl[0][0] > sl[sl.length - 1][0], s.name());
            for (double[] p : sl) {
                assertTrue(p[0] > 0 && p[0] < s.width(), s.name());
                assertTrue(p[1] > 0 && p[1] < 1, s.name());
            }
            // 同一行相邻槽位间距 ≥ 0.25 格
            for (int i = 1; i < sl.length; i++) {
                if (sl[i][1] == sl[i - 1][1]) assertTrue(sl[i - 1][0] - sl[i][0] >= 0.25 - 1e-9, s.name() + " " + i);
            }
            assertTrue(BoardLayout.inputX(s) > BoardLayout.outputX(s));
        }
    }
}
