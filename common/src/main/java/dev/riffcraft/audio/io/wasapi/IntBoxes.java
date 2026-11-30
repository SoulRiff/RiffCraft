package dev.riffcraft.audio.io.wasapi;

/** 预先装箱 0..max 的 Integer，供 Function 回退路径复用参数数组时不分配（超出范围才 Integer.valueOf）。 */
final class IntBoxes {
    private final Integer[] boxes;

    IntBoxes(int max) {
        boxes = new Integer[Math.max(0, max) + 1];
        for (int i = 0; i < boxes.length; i++) boxes[i] = i; // 构造时一次性装箱
    }

    Integer box(int v) { return v >= 0 && v < boxes.length ? boxes[v] : Integer.valueOf(v); }
}
