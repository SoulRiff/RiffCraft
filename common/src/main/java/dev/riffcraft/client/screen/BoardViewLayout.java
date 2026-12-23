package dev.riffcraft.client.screen;

/** 效果器板俯视图里每台效果器画多大（纯计算）。w、h 是 GUI 像素；scale = GUI 像素 / 贴图像素；h = 0 表示放不下。 */
record BoardViewLayout(int w, int h, float scale) {
    /** 效果器实物底图的尺寸（贴图像素）和两台之间的空隙（GUI 像素）。 */
    static final int ART_W = 76, ART_H = 116, GAP = 4;
    /** 再矮就看不清也点不准了。 */
    static final int MIN_H = 22;

    /**
     * 优先按物理像素整数倍画（一个贴图像素正好 k 个屏幕像素），不缺行；
     * 小窗口连 1 倍都放不下时按剩余高度缩小，点开面板的功能要一直在。
     */
    static BoardViewLayout of(int n, int width, int topPos, double guiScale) {
        int room = topPos - 12;
        for (int k = (int) (Math.min(96, room) * guiScale / ART_H); k >= 1; k--) {
            int w = (int) Math.ceil(ART_W * k / guiScale);
            if (fits(n, w, width)) return new BoardViewLayout(w, (int) Math.ceil(ART_H * k / guiScale), (float) (k / guiScale));
        }
        for (int h = Math.min(52, room); h >= MIN_H; h--) {
            int w = Math.ceilDiv(ART_W * h, ART_H);
            if (fits(n, w, width)) return new BoardViewLayout(w, h, (float) h / ART_H);
        }
        return new BoardViewLayout(0, 0, 0);
    }

    private static boolean fits(int n, int w, int width) {
        return n * w + (n - 1) * GAP <= width - 16;
    }
}
