package dev.riffcraft.client.screen;

import dev.riffcraft.ui.KnobMath;

/**
 * 音箱面板的摆放（纯计算）：标题、整台机身、读数铭牌、完成键从上到下。
 * 界面最矮是 240（原版保证的下限），放不下平时的间距时收紧，完成键不能掉出屏幕。
 */
record AmpLayout(int scale, RecordingDeskLayout.Rect view, RecordingDeskLayout.Rect strip, RecordingDeskLayout.Rect done) {
    static final int STRIP_H = 49, DONE_W = 80, DONE_H = 16;

    static AmpLayout of(int width, int height, int viewW, int viewH) {
        int scale = KnobMath.scale(viewW, viewH, width, height, 100);
        int vw = viewW * scale, vh = viewH * scale;
        int left = (width - vw) / 2, top = Math.max(18, (height - vh - STRIP_H - 34) / 2 + 9), stripGap = 8, doneGap = 6;
        if (top + vh + stripGap + STRIP_H + doneGap + DONE_H > height - 2) {
            top = 15;
            stripGap = doneGap = 3;
        }
        var view = new RecordingDeskLayout.Rect(left, top, vw, vh);
        var strip = new RecordingDeskLayout.Rect(left, view.bottom() + stripGap, vw, STRIP_H);
        return new AmpLayout(scale, view, strip, new RecordingDeskLayout.Rect(width / 2 - DONE_W / 2, strip.bottom() + doneGap, DONE_W, DONE_H));
    }
}
