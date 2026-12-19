package dev.riffcraft.client.screen;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScrollStateTest {
    private static ScrollState state(int viewTop, int viewBottom, int contentBottom) {
        ScrollState s = new ScrollState();
        s.setBounds(viewTop, viewBottom, contentBottom);
        return s;
    }

    @Test
    void noScrollbarWhenContentFits() {
        ScrollState s = state(17, 300, 290);
        assertFalse(s.scrollable());
        assertEquals(0, s.maxOffset());
        s.scrollBy(50);
        assertEquals(0, s.offset());   // 放得下：滚轮不动
        // 刚好等高也不需要
        assertFalse(state(17, 300, 300).scrollable());
    }

    @Test
    void clampsAtBothEnds() {
        ScrollState s = state(17, 240, 400);   // 视口 223，内容 383 → 最多滚 160
        assertTrue(s.scrollable());
        assertEquals(160, s.maxOffset());
        s.scrollBy(-30);
        assertEquals(0, s.offset());
        s.scrollBy(1000);
        assertEquals(160, s.offset());
        s.setOffset(-5);
        assertEquals(0, s.offset());
        s.setOffset(999);
        assertEquals(160, s.offset());
    }

    @Test
    void thumbSizeIsProportionalToViewport() {
        ScrollState s = state(0, 200, 400);    // 看到一半 → 滑块是轨道的一半
        assertEquals(100, s.thumbHeight());
        assertEquals(0, s.thumbTop());
        s.setOffset(s.maxOffset());
        assertEquals(100, s.thumbTop());       // 滚到底：滑块贴轨道底
        assertEquals(200, s.thumbTop() + s.thumbHeight());
        s.setOffset(100);
        assertEquals(50, s.thumbTop());        // 滚一半：滑块在正中
        // 内容极长：滑块不小于最小值
        ScrollState tall = state(0, 200, 100_000);
        assertEquals(ScrollState.MIN_THUMB, tall.thumbHeight());
        // 视口有偏移时，滑块位置从视口顶算
        assertEquals(17, state(17, 217, 417).thumbTop());
    }

    @Test
    void dragMapsToOffset() {
        ScrollState s = state(0, 200, 400);    // 滑块 100，可走 100 像素 ↔ 偏移 0..200
        assertEquals(0, s.offsetForDrag(0, 0));
        assertEquals(100, s.offsetForDrag(0, 50));   // 拖半程 → 滚一半
        assertEquals(200, s.offsetForDrag(0, 100));
        assertEquals(200, s.offsetForDrag(0, 500));  // 拖过头：夹住
        assertEquals(0, s.offsetForDrag(100, -500));
        assertEquals(60, s.offsetForDrag(100, -20));
        // 不能滚时拖动没有效果
        assertEquals(0, state(0, 200, 150).offsetForDrag(0, 40));
    }

    @Test
    void resizeReclamps() {
        ScrollState s = state(17, 240, 500);
        s.setOffset(s.maxOffset());
        assertEquals(500 - 240, s.offset());
        s.setBounds(17, 400, 500);              // 窗口变高：最多只能滚 100
        assertEquals(100, s.offset());
        s.setBounds(17, 600, 500);              // 再高：全放得下，回到 0
        assertEquals(0, s.offset());
        assertFalse(s.scrollable());
        s.setBounds(17, 240, 500);              // 再变矮：偏移保持 0，不会乱跳
        assertEquals(0, s.offset());
        s.setOffset(120);
        s.setBounds(17, 240, 520);              // 内容变多（多了警告行）：偏移保留
        assertEquals(120, s.offset());
        s.setBounds(17, 240, 300);              // 内容变少（WASAPI 行消失）：重新夹住
        assertEquals(60, s.offset());
    }

    @Test
    void visibilityFollowsOffset() {
        ScrollState s = state(17, 240, 500);
        assertTrue(s.visible(20, 20));
        assertFalse(s.visible(260, 20));       // 在视口下面
        s.setOffset(100);
        assertEquals(160, s.toScreen(260));
        assertTrue(s.visible(260, 20));
        assertFalse(s.visible(20, 20));        // 滚上去了
        assertTrue(s.visible(100, 20));        // 半截在视口里：算可见（画的时候裁剪）
        assertTrue(s.inViewport(17));
        assertFalse(s.inViewport(16));
        assertFalse(s.inViewport(240));
    }

    // ---- 整个 K 菜单：各种 GUI 缩放和窗口高度下，每个控件都能滚到

    /** 和原版 Window.calculateScale 一样：缩放不让 GUI 小于 320×240（用户选 0 = 自动 = 尽量大）。 */
    private static int effectiveScale(int fbW, int fbH, int requested) {
        int i = 1;
        while (i != requested && i < fbW && i < fbH && fbW / (i + 1) >= 320 && fbH / (i + 1) >= 240) i++;
        return i;
    }

    private static int scaled(int px, int scale) {
        return (int) Math.ceil(px / (double) scale);
    }

    @Test
    void everyControlIsReachableAtAllGuiScales() {
        int[] heights = {240, 300, 360, 480, 600, 720, 768, 900, 1080};
        for (int fbH : heights) for (int req = 1; req <= 4; req++) for (boolean w : new boolean[]{false, true})
            for (int warn = 3; warn <= 5; warn++) for (int info = 1; info <= AudioScreenLayout.MAX_INFO_LINES; info++) {
                int fbW = Math.max(320, fbH * 16 / 9);
                int scale = effectiveScale(fbW, fbH, req);
                int h = scaled(fbH, scale);
                AudioScreenLayout l = AudioScreenLayout.compute(h, warn, w);
                ScrollState s = state(AudioScreenLayout.VIEW_TOP, l.viewBottom(h), l.contentBottom(info));
                List<int[]> bands = new ArrayList<>(l.bands());
                bands.add(0, new int[]{AudioScreenLayout.WARN_TOP, warn * 10 + 6});   // 防回声提醒框
                bands.add(new int[]{l.infoY(), info * 11 - 2});                       // 底部信息区
                String ctx = "fb=" + fbW + "x" + fbH + " scale=" + scale + " h=" + h + " wasapi=" + w + " warn=" + warn + " info=" + info;
                for (int[] b : bands) {
                    // 能找到一个合法偏移让整条落在视口里
                    int lo = Math.max(0, b[0] + b[1] - s.viewBottom()), hi = Math.min(s.maxOffset(), b[0] - s.viewTop());
                    assertTrue(lo <= hi, ctx + " band y=" + b[0] + " h=" + b[1] + " unreachable (max=" + s.maxOffset() + ")");
                }
                // 最底下那条（信息区）在滚到底时完整可见
                int[] last = bands.get(bands.size() - 1);
                int y = last[0] - s.maxOffset();
                assertTrue(y >= s.viewTop() && y + last[1] <= s.viewBottom(), ctx + " bottom not visible at max offset, y=" + y);
                // 内容放得下就不出滚动条
                if (l.contentBottom(info) <= l.viewBottom(h)) assertFalse(s.scrollable(), ctx);
            }
    }

    @Test
    void contentBottomCoversInfoLines() {
        AudioScreenLayout l = AudioScreenLayout.compute(240, 4, true);
        assertTrue(l.contentBottom(1) > l.infoY());
        assertEquals(11, l.contentBottom(3) - l.contentBottom(2));
        assertTrue(l.contentBottom(1) > l.bottom());
    }
}
