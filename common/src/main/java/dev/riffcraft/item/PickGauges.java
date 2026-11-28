package dev.riffcraft.item;

import java.util.List;

/** 拨片厚度（Tortex 式按厚度配色）。厚度只影响拨弦动画的力度感，不影响声音。纯数据，可单元测试。 */
public final class PickGauges {
    private PickGauges() {}

    public record Gauge(String itemId, float mm, int rgb) {}

    public static final List<Gauge> ALL = List.of(
            new Gauge("pick_050", 0.50f, 0xD62A2A),   // 红
            new Gauge("pick_060", 0.60f, 0xE87828),   // 橙
            new Gauge("pick_073", 0.73f, 0xECC828),   // 黄
            new Gauge("pick_088", 0.88f, 0x288C46),   // 绿
            new Gauge("pick_100", 1.00f, 0x2850BE),   // 蓝
            new Gauge("pick_114", 1.14f, 0x783CAA));  // 紫

    /** 拨弦动作幅度倍数：0.50 mm 约 0.8，1.14 mm 约 1.2（薄拨片轻飘、厚拨片扎实）。 */
    public static float force(float mm) {
        return 0.8f + (mm - 0.50f) / 0.64f * 0.4f;
    }
}
