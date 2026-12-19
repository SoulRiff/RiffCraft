package dev.riffcraft.client.screen;

import dev.riffcraft.guide.SetupWizard.Page;

import java.util.ArrayList;
import java.util.List;

/**
 * 设置向导的排布（纯计算，方便测试）。上面标题 + 步骤行固定，下面导航行（上一步 / 跳过 / 下一步）固定贴底，
 * 中间是可滚动的视口，内容按"没滚动时"的 y 排（宽度和 K 菜单一样 300）。
 * 提示文字（没信号、回声说明）总是排在本页控件下面：提示出现或消失时控件不用挪。
 */
public record SetupWizardLayout(int width, int height, int left, int titleY, int stepY, int viewTop, int viewBottom,
                                int contentBottom, List<Box> content, List<Box> nav) {
    public static final int W = 300;
    public static final int LINE = 10;
    /** 滚动条：在内容右边空 4 像素，宽 4。 */
    public static final int BAR_GAP = 4, BAR_W = 4;
    static final int TITLE_Y = 6, STEP_Y = 18, VIEW_TOP = 30;
    static final int NAV_H = 20, NAV_MARGIN = 6;
    /** 导航三个按钮的宽度：上一步 / 跳过进入完整设置 / 下一步（中间各空 4）。 */
    static final int BACK_W = 70, SKIP_W = 148, NEXT_W = 74;
    /** 提示框上下各留的空白。 */
    public static final int BOX_PAD = 3;
    /** 完成页每行左边的物品图标宽度（16 + 4 空隙）。 */
    public static final int ICON_W = 20;

    /** 一个矩形；id 给界面和测试找控件用。 */
    public record Box(String id, int x, int y, int w, int h) {
        public boolean intersects(Box o) {
            return x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h;
        }
    }

    /**
     * @param bodyLines 本页说明文字的行数（宽 W 折行后）
     * @param helpLines 提示的行数（只用于 SIGNAL、LISTEN；0 = 不显示）
     * @param rowLines  完成页三行说明各自的行数（宽 W - ICON_W 折行后）
     */
    public static SetupWizardLayout compute(int width, int height, Page page, int bodyLines, int helpLines, int... rowLines) {
        int left = width / 2 - W / 2;
        int navY = height - NAV_MARGIN - NAV_H;
        int viewBottom = navY - 4;
        List<Box> c = new ArrayList<>();
        int y = VIEW_TOP + 2;
        c.add(new Box("body", left, y, W, Math.max(1, bodyLines) * LINE));
        y += Math.max(1, bodyLines) * LINE + 6;
        switch (page) {
            case INPUT -> {
                y = add(c, new Box("input", left, y, W, 20), 4);
                y = add(c, new Box("channel", left, y, 148, 20), 6);
                y = add(c, new Box("meter", left, y, W, 11), 4);
            }
            case SIGNAL -> {
                y = add(c, new Box("meter", left, y, W, 11), 5);
                y = add(c, new Box("status", left, y, W, LINE), 4);
                if (helpLines > 0) y = add(c, new Box("help", left, y, W, helpLines * LINE + 2 * BOX_PAD), 4);
            }
            case LISTEN -> {
                c.add(new Box("yes", left, y, 148, 20));
                y = add(c, new Box("no", left + 152, y, 148, 20), 6);
                if (helpLines > 0) y = add(c, new Box("help", left, y, W, helpLines * LINE + 2 * BOX_PAD), 4);
            }
            case LATENCY -> {
                y = add(c, new Box("latency", left, y, W, LINE), 5);
                y = add(c, new Box("buffer", left, y, 148, 20), 4);
            }
            case DONE -> {
                for (int i = 0; i < rowLines.length; i++) {
                    y = add(c, new Box("row" + i, left, y, W, Math.max(16, rowLines[i] * LINE)), 6);
                }
            }
        }
        Box last = c.get(c.size() - 1);
        int contentBottom = last.y() + last.h() + 4;
        List<Box> nav = List.of(
                new Box("back", left, navY, BACK_W, NAV_H),
                new Box("skip", left + BACK_W + 4, navY, SKIP_W, NAV_H),
                new Box("next", left + W - NEXT_W, navY, NEXT_W, NAV_H));
        return new SetupWizardLayout(width, height, left, TITLE_Y, STEP_Y, VIEW_TOP, viewBottom, contentBottom, List.copyOf(c), nav);
    }

    private static int add(List<Box> c, Box b, int gap) {
        c.add(b);
        return b.y() + b.h() + gap;
    }

    /** 按 id 找（内容或导航）；没有返回 null。 */
    public Box box(String id) {
        for (Box b : content) if (b.id().equals(id)) return b;
        for (Box b : nav) if (b.id().equals(id)) return b;
        return null;
    }

    public int scrollbarX() { return left + W + BAR_GAP; }
}
