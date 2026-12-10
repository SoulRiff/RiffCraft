package dev.riffcraft.client.screen;

import dev.riffcraft.client.screen.RecordingDeskLayout.Rect;
import dev.riffcraft.ui.PanelLayout;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 推子 / 旋钮：用户动过后 1 秒内保留本地值，之后服务器的值说了算（同一个时钟）。 */
class DeskWidgetSyncTest {
    final long[] clock = {10_000};

    @Test
    void faderFollowsServerAgainAfterOneSecond() {
        PanelFader f = new PanelFader(new Rect(0, 0, 22, 48), 2, Component.literal("v"), v -> { }, () -> clock[0]);
        f.sync(0.5f);
        assertEquals(0.5f, f.value());
        f.set(0.9f);                       // 用户推了一下
        clock[0] += 500;
        f.sync(0.2f);
        assertEquals(0.9f, f.value(), "local value kept right after a touch");
        clock[0] += 501;                   // 距离动手已超过 1 秒
        f.sync(0.2f);
        assertEquals(0.2f, f.value(), "server value wins after 1 s");
    }

    @Test
    void knobFollowsServerAgainAfterOneSecond() {
        PanelLayout.Knob k = new PanelLayout.Knob(36, 10, 4, 0, "tempo", 0, 0, 0);
        StepKnob s = new StepKnob(k, new Rect(0, 0, 20, 20), 0, 0, 2, Component.literal("t"), 40, 240, v -> { }, () -> clock[0]);
        s.sync(120);
        assertEquals(120, s.value());
        s.set(150);
        clock[0] += 500;
        s.sync(100);
        assertEquals(150, s.value());
        clock[0] += 501;
        s.sync(100);
        assertEquals(100, s.value());
    }
}
