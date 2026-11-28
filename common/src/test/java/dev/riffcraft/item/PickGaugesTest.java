package dev.riffcraft.item;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PickGaugesTest {
    @Test
    void sixStandardGauges() {
        assertEquals(6, PickGauges.ALL.size());
        float[] mm = {0.50f, 0.60f, 0.73f, 0.88f, 1.00f, 1.14f};
        String[] ids = {"pick_050", "pick_060", "pick_073", "pick_088", "pick_100", "pick_114"};
        for (int i = 0; i < 6; i++) {
            assertEquals(mm[i], PickGauges.ALL.get(i).mm(), 1e-6);
            assertEquals(ids[i], PickGauges.ALL.get(i).itemId());
        }
    }

    @Test
    void thickerPicksStrumHarder() {
        float prev = 0;
        for (PickGauges.Gauge g : PickGauges.ALL) {
            float f = PickGauges.force(g.mm());
            assertTrue(f > prev, g.itemId());
            assertTrue(f >= 0.7f && f <= 1.3f, g.itemId() + " " + f);
            prev = f;
        }
        assertEquals(1f, PickGauges.force(0.73f), 0.08f);   // 中等厚度 ≈ 原来的动作
    }
}
