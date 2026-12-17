package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.song.Song;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** "更多"抽屉（§18、§19）：放的恰好是从主界面搬走的六项，可按规则沿用 DeskControls。 */
class DeskDrawerTest {
    @Test
    void drawerHoldsExactlyMovedFunctions() {
        assertEquals(List.of("members", "rename", "credits", "clear", "export_wav", "burn"), DeskDrawer.ITEMS);
        for (String item : DeskDrawer.ITEMS) assertFalse(RecordingDeskLayout.MAIN.contains(item), item + " is on the main view");
    }

    @Test
    void drawerHasSixItems() {
        assertEquals(6, DeskDrawer.ITEMS.size());
        var m = DeskDrawer.layout(new Rect(4, 40, 216, 84));
        assertEquals(DeskDrawer.ITEMS, List.copyOf(m.keySet()));
        for (Rect r : m.values()) assertTrue(r.h() >= 12, "items are clickable rows " + r);
    }

    @Test
    void itemsFollowTheExistingRules() {
        Song s = DeskControlsTest.song(true);
        SongState idle = DeskControlsTest.idle(s);
        DeskControls lead = new DeskControls(idle, DeskControlsTest.LEADER), mem = new DeskControls(idle, DeskControlsTest.MEMBER);
        for (String item : List.of("members", "rename", "credits", "clear")) {
            assertTrue(DeskDrawer.enabled(item, lead, 1, true), item);
            assertFalse(DeskDrawer.enabled(item, mem, 1, true), item + ": leader only");
        }
        assertTrue(DeskDrawer.enabled("burn", mem, 1, true), "members may burn (§16)");
        assertFalse(DeskDrawer.enabled("burn", mem, 0, true), "needs a blank disc");
        assertFalse(DeskDrawer.enabled("burn", new DeskControls(new SongState(DeskControlsTest.POS, s, DeskControlsTest.MEMBER2,
                RecPhase.RECORDING, 1), DeskControlsTest.MEMBER), 1, true), "not while recording");
        // 导出 WAV：谁都能导（文件存在自己电脑上），只看本机音轨是否就绪
        assertTrue(DeskDrawer.enabled("export_wav", new DeskControls(idle, DeskControlsTest.OUTSIDER), 0, true));
        assertFalse(DeskDrawer.enabled("export_wav", lead, 0, false));
    }
}
