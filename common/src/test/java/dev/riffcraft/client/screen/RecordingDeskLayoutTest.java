package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.ui.PanelLayout;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 录音台简易版"库乐队"面板（§18）：四种窗口 × GUI 缩放 1–4（按原版规则夹到窗口允许的最大值）下，
 * 主界面的键、6 行音轨、"新建音轨"都在、互不重叠、都在面板外框里；"更多"抽屉展开时也一样（只许盖住音轨列表）。
 * 用 tools/gen_desk.py 生成的真实面板布局文件。
 */
class RecordingDeskLayoutTest {
    /** 窗口（物理像素）。 */
    static final int[][] WINDOWS = {{640, 360}, {854, 480}, {1280, 720}, {1920, 1080}};

    static PanelLayout panel() throws IOException {
        try (InputStream in = RecordingDeskLayoutTest.class.getResourceAsStream("/assets/riffcraft/panels/recording_desk.txt")) {
            assertNotNull(in, "generated panel layout missing (run tools/gen_gear.py)");
            PanelLayout p = PanelLayout.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            assertNotNull(p);
            return p;
        }
    }

    /** 每种窗口 × 请求的缩放 1–4 的布局（缩放按原版规则夹）。 */
    static List<RecordingDeskLayout> everyLayout(PanelLayout p) {
        List<RecordingDeskLayout> out = new ArrayList<>();
        for (int[] w : WINDOWS) for (int s = 1; s <= 4; s++) out.add(RecordingDeskLayout.compute(p, w[0], w[1], s));
        return out;
    }

    static String at(RecordingDeskLayout l) { return "gui " + l.guiW() + "x" + l.guiH(); }

    static void noOverlap(String at, Map<String, Rect> m, String except) {
        List<Map.Entry<String, Rect>> all = new ArrayList<>(m.entrySet());
        all.removeIf(e -> e.getKey().equals(except));
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                assertFalse(all.get(i).getValue().overlaps(all.get(j).getValue()),
                        at + ": " + all.get(i).getKey() + " overlaps " + all.get(j).getKey());
            }
        }
    }

    @Test
    void effectiveScaleClamps() {
        assertEquals(1, RecordingDeskLayout.effectiveScale(4, 640, 360));
        assertEquals(4, RecordingDeskLayout.effectiveScale(4, 1920, 1080));
        assertEquals(2, RecordingDeskLayout.effectiveScale(3, 854, 480));
        assertEquals(3, RecordingDeskLayout.effectiveScale(0, 1280, 720), "0 = auto: the largest that fits");
        assertEquals(1, RecordingDeskLayout.effectiveScale(2, 300, 200), "never below 1");
    }

    @Test
    void allControlsFitAtEveryScale() throws IOException {
        PanelLayout p = panel();
        for (RecordingDeskLayout l : everyLayout(p)) {
            String at = at(l);
            assertTrue(l.guiW() >= 320 && l.guiH() >= 240, at);
            assertTrue(l.frame().inside(l.guiW(), l.guiH()), at + " panel frame " + l.frame());
            assertTrue(l.titleY() >= 0 && l.titleY() + 9 <= l.frame().y(), at + " title");
            Map<String, Rect> c = l.controls();
            for (String n : RecordingDeskLayout.MAIN) assertTrue(c.containsKey(n), at + " missing " + n);
            for (int i = 0; i < RecordingDeskLayout.ROWS; i++) {
                for (String part : RecordingDeskLayout.ROW_PARTS) {
                    Rect r = c.get(part + i);
                    assertNotNull(r, at + " missing " + part + i);
                    assertTrue(l.get("rows").contains(r), at + " " + part + i + " outside the track list");
                }
            }
            assertTrue(c.containsKey("add_track"), at);
            assertFalse(c.get("add_track").overlaps(l.get("rows")), at + " add_track sits after the list");
            noOverlap(at, c, "rows");
            for (var e : c.entrySet()) assertTrue(l.frame().contains(e.getValue()), at + " " + e.getKey() + " off the panel");

            // "新建音轨"的小菜单
            assertEquals(RecordingDeskLayout.ADD_MENU, List.copyOf(l.addMenu().keySet()));
            for (Rect r : l.addMenu().values()) assertTrue(l.frame().contains(r), at + " add menu");

            // "更多"抽屉：项互不重叠、在面板里、只盖住音轨列表（不盖走带键和"更多"键）
            Map<String, Rect> d = l.drawer();
            assertEquals(DeskDrawer.ITEMS, List.copyOf(d.keySet()));
            noOverlap(at + " drawer", d, "");
            for (var e : d.entrySet()) {
                assertTrue(l.frame().contains(e.getValue()), at + " drawer " + e.getKey());
                assertTrue(l.get("rows").contains(e.getValue()), at + " drawer " + e.getKey() + " covers only the track list");
                for (String keep : List.of("rew", "play", "rec", "more", "done", "status")) {
                    assertFalse(e.getValue().overlaps(l.get(keep)), at + " drawer " + e.getKey() + " covers " + keep);
                }
            }
            assertTrue(l.get("rows").contains(l.sheet()), at + " drawer sheets cover only the track list");
        }
    }

    @Test
    void moveKeysSitInTheBottomBar() throws IOException {
        for (RecordingDeskLayout l : everyLayout(panel())) {
            String at = at(l);
            Rect add = l.get("add_track");
            Rect last = null;
            for (String k : RecordingDeskLayout.MOVE_KEYS) {
                Rect r = l.get(k);
                assertEquals(add.y(), r.y(), at + " " + k + " on the bottom bar row");
                assertTrue(r.x() > add.right(), at + " " + k + " after add_track");
                assertTrue(l.get("rows").bottom() <= r.y(), at + " " + k + " below the track list");
                if (last != null) assertTrue(r.x() >= last.right(), at + " " + k + " after the previous key");
                last = r;
            }
            // 翻页数字（"1/2"，约 17 像素宽）画在 prev 左边 4 像素，键不能压到它
            assertTrue(last.right() <= l.get("prev").x() - 4 - 17, at + " move keys clear the page number");
        }
    }

    @Test
    void compactPixelSizes() throws IOException {
        RecordingDeskLayout l = RecordingDeskLayout.compute(panel(), 1920, 1080, 2);
        for (String k : List.of("rew", "play", "rec", "metro", "mute0", "solo0", "delete0")) {
            assertEquals(12, l.get(k).w(), k);
            assertEquals(12, l.get(k).h(), k);
        }
        assertEquals(40, l.get("fader0").w());
        assertEquals(6, l.get("fader0").h());
        assertEquals(RecordingDeskLayout.ROW_H, l.get("name1").y() - l.get("name0").y(), "row height");
        assertEquals(14, RecordingDeskLayout.ROW_H);
        assertEquals(6, RecordingDeskLayout.ROWS);
        assertTrue(l.get("status").h() >= 11, "status fits the 9-px font");
        assertTrue(l.get("name0").h() >= 10, "track names fit the font");
    }

    @Test
    void mainViewHasNoForeignControls() throws IOException {
        // 搬进"更多"抽屉的和别处（K 菜单、效果器、鼓机、刻录机、个人设置）的功能都不在主界面上
        List<String> gone = List.of("name_box", "export", "band", "add", "remove", "clear", "burn", "credits", "members", "rename");
        List<String> foreign = List.of("device", "input_gain", "gain", "latency", "tone", "effect", "amplifier", "pedal", "drum", "riffsong",
                "import", "others_volume", "knob");
        for (RecordingDeskLayout l : everyLayout(panel())) {
            for (String k : l.controls().keySet()) {
                assertFalse(gone.contains(k), at(l) + " " + k + " belongs in the drawer");
                String low = k.toLowerCase(Locale.ROOT);
                for (String f : foreign) assertFalse(low.contains(f), at(l) + " " + k + " belongs elsewhere (" + f + ")");
            }
        }
        for (String k : panel().rects().keySet()) assertFalse(gone.contains(k), "panel file still has " + k);
        assertTrue(panel().knobs().isEmpty(), "no knobs on the compact panel (BPM / bars are the displays)");
    }
}
