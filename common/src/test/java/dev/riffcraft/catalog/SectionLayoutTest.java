package dev.riffcraft.catalog;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SectionLayoutTest {
    @Test void headerRowThenItemsThenPadding() {
        List<Integer> l = SectionLayout.layout(List.of(3, 10), 9);
        assertEquals(0, l.size() % 9);
        for (int i = 0; i < 9; i++) assertEquals(SectionLayout.HEADER, l.get(i));
        assertEquals(List.of(0, 1, 2), l.subList(9, 12));
        for (int i = 12; i < 18; i++) assertEquals(SectionLayout.PAD, l.get(i));
        for (int i = 18; i < 27; i++) assertEquals(SectionLayout.HEADER, l.get(i));
        List<Integer> second = new ArrayList<>();
        for (int i = 0; i < 10; i++) second.add(3 + i);
        assertEquals(second, l.subList(27, 37));
        for (int i = 37; i < 45; i++) assertEquals(SectionLayout.PAD, l.get(i));
        assertEquals(45, l.size());
    }

    @Test void emptySectionsAreSkipped() {
        List<Integer> l = SectionLayout.layout(List.of(0, 2), 9);
        assertEquals(18, l.size());
        assertEquals(SectionLayout.HEADER, l.get(0));
        assertEquals(0, l.get(9));
    }

    @Test void headerRowsReportsWhichSectionEachHeaderBelongsTo() {
        assertEquals(List.of(new int[]{0, 0}, new int[]{2, 1}).size(), SectionLayout.headerRows(List.of(3, 10), 9).size());
        assertArrayEquals(new int[]{2, 1}, SectionLayout.headerRows(List.of(3, 10), 9).get(1));   // 第 2 行是第 1 个分类的标题
        assertArrayEquals(new int[]{0, 1}, SectionLayout.headerRows(List.of(0, 2), 9).get(0));   // 空分类不出标题
    }
}
