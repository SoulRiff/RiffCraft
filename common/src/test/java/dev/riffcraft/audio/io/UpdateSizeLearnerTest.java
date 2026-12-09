package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UpdateSizeLearnerTest {
    private static final int WINDOW = 10;   // 测试里每窗 10 步（实际约 1 秒的写次数）

    /** 喂一个窗口：除了 peak 那一步，其余都是 base（模拟 480 帧一阵的混音 + 中间几次 0 跳变）。 */
    private static boolean window(UpdateSizeLearner l, long base, long peak) {
        boolean changed = false;
        for (int i = 0; i < WINDOW; i++) changed |= l.onStep(i == 3 ? peak : (i % 4 == 0 ? base : 0));
        return changed;
    }

    @Test
    void isolatedGcSpikesNeverRatchet() {
        UpdateSizeLearner l = new UpdateSizeLearner(480, 2048, WINDOW);
        // 整个会话里零星的 GC 卡顿（每次一个窗口），中间隔着正常窗口：旧的"累计 3 次"会把周期顶上去
        for (int k = 0; k < 20; k++) {
            assertFalse(window(l, 480, 1900));
            for (int j = 0; j < 5; j++) assertFalse(window(l, 480, 480));
        }
        assertEquals(480, l.current());
    }

    @Test
    void twoAdjacentSpikesAreNotEnough() {
        UpdateSizeLearner l = new UpdateSizeLearner(480, 2048, WINDOW);
        window(l, 480, 1500);
        window(l, 480, 1600);
        window(l, 480, 480);    // 回到正常：连续计数清零
        window(l, 480, 1500);
        window(l, 480, 1550);
        assertEquals(480, l.current());
    }

    @Test
    void spikesThatDisagreeDoNotAdopt() {
        UpdateSizeLearner l = new UpdateSizeLearner(480, 2048, WINDOW);
        window(l, 480, 600);
        window(l, 480, 1800);   // 差太多（±25% 之外）：重新计
        window(l, 480, 700);
        assertEquals(480, l.current());
    }

    @Test
    void sustainedLargerPeriodIsAdopted() {
        UpdateSizeLearner l = new UpdateSizeLearner(480, 2048, WINDOW);
        assertFalse(window(l, 1024, 1024));
        assertFalse(window(l, 1024, 1056));
        assertTrue(window(l, 1024, 1024));
        assertEquals(1056, l.current());   // 取连续几窗里最大的，宁大勿小
        for (int j = 0; j < 10; j++) assertFalse(window(l, 1024, 1024));
        assertEquals(1056, l.current());
    }

    @Test
    void clampedToMax() {
        UpdateSizeLearner l = new UpdateSizeLearner(480, 2048, WINDOW);
        for (int j = 0; j < 3; j++) window(l, 4000, 4000);
        assertEquals(2048, l.current());
        for (int j = 0; j < 5; j++) assertFalse(window(l, 4000, 4000));
    }
}
