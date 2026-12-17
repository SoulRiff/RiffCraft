package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 录音台的"更多"抽屉（§18、§19）：不常用的功能从主界面搬到这里——成员管理、改歌名、唱片信息、清空、导出 WAV、刻录唱片。
 * 抽屉从面板右侧滑出，盖在音轨列表上（不改主界面布局），点抽屉外或按 Esc 收起。
 * 这里是纯逻辑：项的顺序、排布、可按规则（沿用 {@link DeskControls}，不另立规则）、滑出动画的位移。绘制在 {@link RecordingDeskScreen}。
 */
public final class DeskDrawer {
    private DeskDrawer() {}

    /** 显示顺序即列表顺序。 */
    public static final List<String> ITEMS = List.of("members", "rename", "credits", "clear", "export_wav", "burn");
    /** 抽屉宽（GUI 像素）：放得下"导出 WAV""唱片信息"这类四个汉字的标签和一个小图标。 */
    public static final int WIDTH = 100;
    /** 滑出动画时长（毫秒）。 */
    public static final long SLIDE_MS = 120;

    /** 抽屉各项的矩形：贴着音轨列表区域 area 的右边，从上往下等高排满。 */
    public static Map<String, Rect> layout(Rect area) {
        int w = Math.min(WIDTH, area.w());
        int h = area.h() / ITEMS.size();
        Map<String, Rect> out = new LinkedHashMap<>();
        for (int i = 0; i < ITEMS.size(); i++) out.put(ITEMS.get(i), new Rect(area.right() - w, area.y() + i * h, w, h));
        return Collections.unmodifiableMap(out);
    }

    /** 抽屉整体（各项的外包框）。 */
    public static Rect bounds(Map<String, Rect> items) {
        Rect first = items.get(ITEMS.get(0)), last = items.get(ITEMS.get(ITEMS.size() - 1));
        return new Rect(first.x(), first.y(), first.w(), last.bottom() - first.y());
    }

    /**
     * 某一项现在能不能按（规则都是原来主界面上的）：成员管理 = 队长（能加或能移除）；改歌名、唱片信息、清空 = 队长；
     * 刻录 = {@link DeskControls#burn}；导出 WAV 谁都能导，只看本机这首歌的音轨是否都解码好了、没有导出在进行（exportReady）。
     */
    public static boolean enabled(String item, DeskControls c, int blankDiscs, boolean exportReady) {
        return switch (item) {
            case "members" -> c.addMember() || c.removeMember();
            case "rename" -> c.rename();
            case "credits" -> c.credits();
            case "clear" -> c.clear();
            case "export_wav" -> exportReady;
            case "burn" -> c.burn(blankDiscs);
            default -> false;
        };
    }

    /** 滑出动画：打开后 elapsedMs 毫秒时，抽屉还要往右挪多少像素（0 = 完全滑出）。先快后慢。 */
    public static int slideOffset(long elapsedMs, int width) {
        if (elapsedMs >= SLIDE_MS) return 0;
        double t = Math.max(0, elapsedMs) / (double) SLIDE_MS;
        double left = (1 - t) * (1 - t);
        return (int) Math.round(width * left);
    }
}
