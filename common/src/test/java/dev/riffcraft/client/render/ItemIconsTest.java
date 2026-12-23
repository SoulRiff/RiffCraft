package dev.riffcraft.client.render;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ItemIconsTest {
    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath("riffcraft", path); }

    @Test
    void picksTheIconForTheItem() {
        var have = Set.of(id("icon/pedal_x"), id("icon/pedal_x_on"), id("icon/guitar_y"), id("icon/guitar_y_strung"), id("icon/guitar_old"));
        assertEquals(id("icon/pedal_x"), ItemIcons.pick(id("pedal_x"), null, have::contains));
        assertEquals(id("icon/pedal_x_on"), ItemIcons.pick(id("pedal_x"), "_on", have::contains));
        assertEquals(id("icon/guitar_y"), ItemIcons.pick(id("guitar_y"), null, have::contains), "没上弦：默认那张（带断弦）");
        assertEquals(id("icon/guitar_y_strung"), ItemIcons.pick(id("guitar_y"), "_strung", have::contains));
        assertEquals(id("icon/guitar_old"), ItemIcons.pick(id("guitar_old"), "_strung", have::contains), "没有对应状态的图就用普通的");
        assertNull(ItemIcons.pick(id("pick"), "_strung", have::contains), "没有图标的物品照旧画原来的模型");
    }
}
