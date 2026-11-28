package dev.riffcraft.signal;

/**
 * 效果器板布局（局部坐标：x 0～width，从玩家看左到右；z 0～1，0 为靠近玩家的前沿——即朝北模型的正面）。
 * 信号从右（输入端）往左流，槽位 0 最靠近输入。超过 6 个分两排：先前排、再后排，每排都从右往左。
 */
public final class BoardLayout {
    private BoardLayout() {}

    public static double[][] slots(BoardSize s) {
        int n = s.slotCount();
        int rows = n > 6 ? 2 : 1;
        int perRow = (n + rows - 1) / rows;
        double step = Math.min(0.3, (s.width() - 0.2) / perRow);
        double[][] out = new double[n][2];
        for (int i = 0; i < n; i++) {
            int row = i / perRow, col = i % perRow;
            double z = rows == 1 ? 0.5 : (row == 0 ? 0.30 : 0.70);   // 第 0 排是前排（靠近玩家），和界面里的下排对应
            double span = step * (perRow - 1);
            double right = s.width() / 2.0 + span / 2.0;
            out[i][0] = right - col * step;
            out[i][1] = z;
        }
        return out;
    }

    public static double inputX(BoardSize s) { return s.width() - 0.05; }

    public static double outputX(BoardSize s) { return 0.05; }
}
