package dev.riffcraft.client.screen;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BoardViewLayoutTest {
    /** 界面高 h 时效果器板界面的顶边（面板高 166）。 */
    private static int top(int h) { return (h - 166) / 2; }

    @Test
    void smallWindowsKeepAClickableView() {
        for (int n : new int[]{4, 6, 12}) {
            for (int gs = 2; gs <= 4; gs++) {
                for (int[] s : new int[][]{{320, 240}, {427, 240}, {480, 270}}) {
                    BoardViewLayout b = BoardViewLayout.of(n, s[0], top(s[1]), gs);
                    assertTrue(b.h() >= BoardViewLayout.MIN_H, n + " pedals @ " + s[0] + "x" + s[1] + " gui " + gs);
                    assertTrue(b.h() <= top(s[1]) - 12);
                    assertTrue(n * b.w() + (n - 1) * BoardViewLayout.GAP <= s[0] - 16);
                }
            }
        }
    }

    @Test
    void bigWindowsUseWholePixels() {
        BoardViewLayout b = BoardViewLayout.of(6, 640, top(360), 2);
        assertEquals(1, b.scale() * 2 % 1 + 1, 1e-6, "整数个屏幕像素");
        assertEquals(58, b.h());
    }

    @Test
    void noRoomMeansNoView() {
        assertEquals(0, BoardViewLayout.of(6, 427, 20, 2).h());
    }
}
