package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;

/**
 * 刻录机界面"导入"页的排布（纯计算，方便测试）：标题、文件列表、问题列表、状态行和进度条、"导入"和"返回"两个键。
 * 控件是朴素的原版风格，面板贴图和外观在 Task 13 统一打磨。所有坐标是 GUI 像素。
 */
public record DiscImportLayout(int titleY, Rect list, int rows, Rect problems, int problemLines, Rect status, Rect progress,
                               Rect start, Rect back) {
    static final int MARGIN = 8, TITLE_H = 14, ROW_H = 12, LINE_H = 10, BUTTON_W = 96, BUTTON_H = 20, GAP = 4, STATUS_H = 12, BAR_H = 4;
    static final int PROBLEM_LINES = 4;

    public static DiscImportLayout compute(int width, int height) {
        int buttonsY = height - MARGIN - BUTTON_H;
        int barY = buttonsY - GAP - BAR_H;
        int statusY = barY - STATUS_H;
        int problemsH = PROBLEM_LINES * LINE_H;
        int problemsY = statusY - GAP - problemsH;
        int listY = MARGIN + TITLE_H;
        int listH = problemsY - GAP - listY;
        int rows = Math.max(0, listH / ROW_H);
        int w = width - 2 * MARGIN;
        Rect list = new Rect(MARGIN, listY, w, rows * ROW_H);
        Rect problems = new Rect(MARGIN, problemsY, w, problemsH);
        Rect status = new Rect(MARGIN, statusY, w, STATUS_H);
        Rect progress = new Rect(MARGIN, barY, w, BAR_H);
        Rect back = new Rect(width / 2 + GAP / 2, buttonsY, BUTTON_W, BUTTON_H);
        Rect start = new Rect(width / 2 - GAP / 2 - BUTTON_W, buttonsY, BUTTON_W, BUTTON_H);
        return new DiscImportLayout(MARGIN, list, rows, problems, PROBLEM_LINES, status, progress, start, back);
    }

    /** 鼠标所在的行号（相对于可见的第一行）；不在列表里为 -1。 */
    public int rowAt(double mx, double my) {
        if (!list.contains(mx, my)) return -1;
        int r = (int) ((my - list.y()) / ROW_H);
        return r < rows ? r : -1;
    }
}
