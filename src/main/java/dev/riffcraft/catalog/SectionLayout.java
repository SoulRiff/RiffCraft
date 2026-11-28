package dev.riffcraft.catalog;

import java.util.ArrayList;
import java.util.List;

/**
 * 创造模式物品栏分段排版：每个分类先占一整行标题，再放物品，最后补齐到整行；空分类跳过。
 * 序列元素：HEADER（标题行格子）、PAD（行尾空位）、或物品在原列表中的序号。纯逻辑。
 */
public final class SectionLayout {
    public static final int HEADER = -1, PAD = -2;

    private SectionLayout() {}

    public static List<Integer> layout(List<Integer> sectionSizes, int columns) {
        List<Integer> out = new ArrayList<>();
        int index = 0;
        for (int size : sectionSizes) {
            if (size <= 0) continue;
            for (int i = 0; i < columns; i++) out.add(HEADER);
            for (int i = 0; i < size; i++) out.add(index++);
            while (out.size() % columns != 0) out.add(PAD);
        }
        return out;
    }

    /** 每个标题行：{行号, 分类序号}。 */
    public static List<int[]> headerRows(List<Integer> sectionSizes, int columns) {
        List<int[]> out = new ArrayList<>();
        int row = 0;
        for (int s = 0; s < sectionSizes.size(); s++) {
            int size = sectionSizes.get(s);
            if (size <= 0) continue;
            out.add(new int[]{row, s});
            row += 1 + (size + columns - 1) / columns;
        }
        return out;
    }
}
