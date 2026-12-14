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

    /** 滚动视口的顶边：标题（y=6）固定在上面不滚，下面的全部内容都在视口里滚。 */
    static final int VIEW_TOP = 17;
    /** 底部信息区最多几行：WASAPI 状态（紧凑时）、延迟、在用设备、警告/状态、蓝牙提示、回声提示、平台提示。 */
    static final int MAX_INFO_LINES = 7;
    static final int INFO_LINE = 11;

    /** 视口底边（窗口底）。 */
    public int viewBottom(int height) { return height; }

    /** 内容最下面（含底部信息区 infoLines 行，最后一行文字下面留 4 像素）。 */
    public int contentBottom(int infoLines) {
        return infoY + Math.max(1, infoLines) * INFO_LINE + 2;
    }
}
