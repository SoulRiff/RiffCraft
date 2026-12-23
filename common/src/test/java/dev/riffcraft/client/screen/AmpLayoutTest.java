package dev.riffcraft.client.screen;

import dev.riffcraft.ui.PanelLayout;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class AmpLayoutTest {
    /** 每台音箱、每种常见界面大小（含原版下限 320 × 240）：全部在屏幕里，互不重叠。 */
    @Test
    void everythingStaysOnScreen() throws Exception {
        int[][] screens = {{320, 240}, {427, 240}, {480, 270}, {640, 360}, {854, 480}, {960, 540}};
        int amps = 0;
        try (var files = Files.list(Path.of(AmpLayoutTest.class.getResource("/assets/riffcraft/panels").toURI()))) {
            for (Path f : files.filter(p -> p.getFileName().toString().startsWith("amp_")).toList()) {
                PanelLayout p = PanelLayout.parse(Files.readString(f));
                amps++;
                for (int[] s : screens) {
                    AmpLayout a = AmpLayout.of(s[0], s[1], p.viewW(), p.viewH());
                    String at = f.getFileName() + " @ " + s[0] + "x" + s[1];
                    assertTrue(a.view().x() >= 0 && a.view().right() <= s[0], at + " width");
                    assertTrue(a.view().y() - 13 >= 0, at + " title");
                    assertTrue(a.strip().y() > a.view().bottom() && a.done().y() > a.strip().bottom(), at + " overlap");
                    assertTrue(a.done().bottom() <= s[1], at + " done key ends at " + a.done().bottom());
                }
            }
        }
        assertEquals(5, amps);
    }
}
