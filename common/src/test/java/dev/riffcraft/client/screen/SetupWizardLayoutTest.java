package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.SetupWizardLayout.Box;
import dev.riffcraft.guide.SetupWizard.Page;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SetupWizardLayoutTest {
    private static final int[][] WINDOWS = {{640, 360}, {854, 480}, {1280, 720}, {1920, 1080}, {320, 240}};

    /** 和原版 Window.calculateScale 一样：缩放不让 GUI 小于 320×240。 */
    private static int effectiveScale(int fbW, int fbH, int requested) {
        int i = 1;
        while (i != requested && i < fbW && i < fbH && fbW / (i + 1) >= 320 && fbH / (i + 1) >= 240) i++;
        return i;
    }

    private static int scaled(int px, int scale) {
        return (int) Math.ceil(px / (double) scale);
    }

    @Test
    void wizardFitsAllScales() {
        for (int[] win : WINDOWS) for (int req = 1; req <= 4; req++) {
            int scale = effectiveScale(win[0], win[1], req);
            int w = scaled(win[0], scale), h = scaled(win[1], scale);
            for (Page page : Page.values()) for (int body = 1; body <= 6; body++) for (int help = 0; help <= 8; help += 2)
                for (int row = 1; row <= 3; row++) {
                    SetupWizardLayout l = SetupWizardLayout.compute(w, h, page, body, help, row, row, row);
                    check(l, "win=" + win[0] + "x" + win[1] + " scale=" + scale + " gui=" + w + "x" + h + " " + page
                            + " body=" + body + " help=" + help + " row=" + row);
                }
        }
    }

    private static void check(SetupWizardLayout l, String ctx) {
        List<Box> content = l.content(), nav = l.nav();
        assertFalse(nav.isEmpty(), ctx);
        // 导航行：在屏幕里、互不相交、在滚动视口下面
        for (Box b : nav) {
            assertTrue(b.x() >= 0 && b.x() + b.w() <= l.width() && b.y() >= l.viewBottom() && b.y() + b.h() <= l.height(),
                    ctx + " nav " + b + " out of screen");
        }
        assertDisjoint(nav, ctx);
        // 内容：横向在屏幕里（滚动条也在），纵向从视口顶开始、到 contentBottom 为止
        assertTrue(l.scrollbarX() + SetupWizardLayout.BAR_W <= l.width(), ctx + " scrollbar off screen");
        for (Box b : content) {
            assertTrue(b.x() >= 0 && b.x() + b.w() <= l.scrollbarX(), ctx + " content " + b + " out horizontally");
            assertTrue(b.y() >= l.viewTop() && b.y() + b.h() <= l.contentBottom(), ctx + " content " + b + " out vertically");
        }
        assertDisjoint(content, ctx);
        // 每一条都能滚到完整露出来
        ScrollState s = new ScrollState();
        s.setBounds(l.viewTop(), l.viewBottom(), l.contentBottom());
        for (Box b : content) {
            int lo = Math.max(0, b.y() + b.h() - s.viewBottom()), hi = Math.min(s.maxOffset(), b.y() - s.viewTop());
            assertTrue(lo <= hi, ctx + " " + b + " unreachable (max=" + s.maxOffset() + ")");
        }
        assertTrue(l.titleY() + 10 <= l.stepY() && l.stepY() + 10 <= l.viewTop(), ctx + " header overlaps");
    }

    private static void assertDisjoint(List<Box> boxes, String ctx) {
        for (int i = 0; i < boxes.size(); i++) for (int j = i + 1; j < boxes.size(); j++) {
            assertFalse(boxes.get(i).intersects(boxes.get(j)), ctx + " " + boxes.get(i) + " overlaps " + boxes.get(j));
        }
    }

    @Test
    void eachPageHasItsControls() {
        assertNotNull(SetupWizardLayout.compute(427, 240, Page.INPUT, 2, 0).box("input"));
        assertNotNull(SetupWizardLayout.compute(427, 240, Page.INPUT, 2, 0).box("channel"));
        assertNotNull(SetupWizardLayout.compute(427, 240, Page.INPUT, 2, 0).box("meter"));
        assertNotNull(SetupWizardLayout.compute(427, 240, Page.SIGNAL, 2, 0).box("status"));
        assertNull(SetupWizardLayout.compute(427, 240, Page.SIGNAL, 2, 0).box("help"));
        assertNotNull(SetupWizardLayout.compute(427, 240, Page.SIGNAL, 2, 3).box("help"));
        assertNotNull(SetupWizardLayout.compute(427, 240, Page.LISTEN, 2, 0).box("yes"));
        assertNotNull(SetupWizardLayout.compute(427, 240, Page.LATENCY, 2, 0).box("buffer"));
        assertNotNull(SetupWizardLayout.compute(427, 240, Page.DONE, 1, 0, 1, 2, 1).box("row2"));
        for (String n : new String[]{"back", "skip", "next"}) {
            assertNotNull(SetupWizardLayout.compute(427, 240, Page.INPUT, 2, 0).box(n), n);
        }
    }

    @Test
    void helpGoesBelowTheControlsSoWidgetsNeverMove() {
        // 提示出现 / 消失时控件位置不变（控件在 init 里摆好，不跟着重排）
        for (Page p : Page.values()) {
            SetupWizardLayout a = SetupWizardLayout.compute(427, 240, p, 3, 0, 1, 1, 1);
            SetupWizardLayout b = SetupWizardLayout.compute(427, 240, p, 3, 5, 1, 1, 1);
            for (Box x : a.content()) assertEquals(x, b.box(x.id()), p + " " + x.id());
        }
    }
}
