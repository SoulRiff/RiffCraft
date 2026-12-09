package dev.riffcraft.client.screen;

import java.util.ArrayList;
import java.util.List;

/** K 菜单的竖向排布（纯计算，方便测试）：窗口矮就收成紧凑模式（其他玩家只留一排、状态行挪到底部信息区）。 */
public record AudioScreenLayout(boolean compact, int rowCap, int meterY, int devY, int chanY, int exclusiveY, int statusY,
                                int levelY, int pickY, int othersY, int shareY, int listY, int outStatusY, int testY, int infoY,
                                boolean wasapi) {
    static final int WARN_TOP = 20;
    /** 不含 / 含 WASAPI 两行（独占开关 24 + 状态行 11）时，完整排布需要的窗口高度。 */
    static final int FULL_HEIGHT = 314, FULL_HEIGHT_WASAPI = FULL_HEIGHT + 35;

    public static AudioScreenLayout compute(int height, int warnLineCount, boolean wasapi) {
        boolean compact = height < (wasapi ? FULL_HEIGHT_WASAPI : FULL_HEIGHT);
        int rowCap = compact ? 2 : 4;
        int meterY = WARN_TOP + warnLineCount * 10 + 12;
        int y = meterY + 16;
        int devY = y; y += 24;
        int chanY = y; y += 24;
        int exclusiveY = -1, statusY = -1;
        if (wasapi) {
            exclusiveY = y; y += 24;
            if (!compact) { statusY = y; y += 11; }
        }
        int levelY = y; y += 24;
        int pickY = y; y += 24;
        int othersY = y; y += 24;
        int shareY = y; y += 24;
        int listY = y;
        y += rowCap / 2 * 14 + 12;
        int outStatusY = y - 2;
        y += 10;
        int testY = y;
        return new AudioScreenLayout(compact, rowCap, meterY, devY, chanY, exclusiveY, statusY, levelY, pickY, othersY, shareY,
                listY, outStatusY, testY, testY + 26, wasapi);
    }

    /** 从上到下占用的竖条 {y, 高度}（测试检查不重叠、不出窗口）。 */
    public List<int[]> bands() {
        List<int[]> b = new ArrayList<>();
        b.add(new int[]{meterY, 11});
        b.add(new int[]{devY, 20});
        b.add(new int[]{chanY, 20});
        if (exclusiveY >= 0) b.add(new int[]{exclusiveY, 20});
        if (statusY >= 0) b.add(new int[]{statusY, 10});
        b.add(new int[]{levelY, 20});
        b.add(new int[]{pickY, 20});
        b.add(new int[]{othersY, 20});
        b.add(new int[]{shareY, 20});
        b.add(new int[]{listY, rowCap / 2 * 14});
        b.add(new int[]{outStatusY, 10});
        b.add(new int[]{testY, 20});
        return b;
    }

    public int bottom() { return testY + 20; }
}
