package dev.riffcraft.client.screen;

/**
 * 竖向滚动的纯计算（不碰 Minecraft 类，方便测试）。坐标都是屏幕 GUI 坐标：
 * 视口是 [viewTop, viewBottom)；内容按"没滚动时"的 y 排好，最下面到 contentBottom。
 * 偏移 offset = 内容往上挪了多少像素；滚动条轨道就是视口那一竖条。
 */
public final class ScrollState {
    /** 滑块最矮多少像素（内容再长也能抓得住）。 */
    public static final int MIN_THUMB = 8;

    private int viewTop, viewBottom, contentBottom;
    private int offset;

    /** 窗口大小、GUI 缩放、行数变了都调这个：偏移保留，只是重新夹到合法范围。 */
    public void setBounds(int viewTop, int viewBottom, int contentBottom) {
        this.viewTop = viewTop;
        this.viewBottom = Math.max(viewTop, viewBottom);
        this.contentBottom = contentBottom;
        setOffset(offset);
    }

    public int viewTop() { return viewTop; }
    public int viewBottom() { return viewBottom; }
    public int viewHeight() { return viewBottom - viewTop; }
    public int contentHeight() { return Math.max(0, contentBottom - viewTop); }

    public int maxOffset() { return Math.max(0, contentHeight() - viewHeight()); }

    /** 内容比视口高才需要滚动条。 */
    public boolean scrollable() { return maxOffset() > 0; }

    public int offset() { return offset; }

    public void setOffset(int o) { offset = Math.max(0, Math.min(maxOffset(), o)); }

    public void scrollBy(int d) { setOffset(offset + d); }

    /** 滑块高度 = 轨道高 × 视口/内容，不小于 MIN_THUMB。 */
    public int thumbHeight() {
        int track = viewHeight();
        if (!scrollable()) return track;
        long h = (long) track * track / contentHeight();
        return (int) Math.min(track, Math.max(MIN_THUMB, h));
    }

    /** 滑块顶边的屏幕 y。 */
    public int thumbTop() {
        int max = maxOffset();
        if (max == 0) return viewTop;
        return viewTop + (int) Math.round((double) (viewHeight() - thumbHeight()) * offset / max);
    }

    /** 从 startOffset 开始拖滑块，鼠标竖向移动了 dy：换算成新的偏移（已夹住）。 */
    public int offsetForDrag(int startOffset, double dy) {
        int travel = viewHeight() - thumbHeight(), max = maxOffset();
        if (travel <= 0 || max == 0) return Math.max(0, Math.min(max, startOffset));
        return Math.max(0, Math.min(max, (int) Math.round(startOffset + dy * max / travel)));
    }

    /** 内容 y → 现在画在屏幕上的 y。 */
    public int toScreen(int contentY) { return contentY - offset; }

    /** 内容里 [y, y+h) 这一条现在有没有露在视口里（露一半也算，画的时候靠裁剪）。 */
    public boolean visible(int contentY, int h) {
        int s = toScreen(contentY);
        return s < viewBottom && s + h > viewTop;
    }

    /** 鼠标的屏幕 y 在不在视口里（视口外的点击不能落到被裁掉的控件上）。 */
    public boolean inViewport(double mouseY) { return mouseY >= viewTop && mouseY < viewBottom; }
}
