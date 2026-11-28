package dev.riffcraft.item;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.catalog.GeneratedCatalog;
import dev.riffcraft.catalog.GuitarEntry;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 按生成的目录注册所有吉他物品（保持目录顺序）。 */
public final class CatalogItems {
    private CatalogItems() {}

    public static final Map<String, DeferredItem<GuitarItem>> GUITARS = new LinkedHashMap<>();

    static {
        for (GuitarEntry e : GeneratedCatalog.GUITARS) {
            GUITARS.put(e.itemId(), ModRegistry.ITEMS.register(e.itemId(), () -> new GuitarItem(new Item.Properties().stacksTo(1), e)));
        }
    }

    /** 触发静态注册（在 ModRegistry.register 之前调用）。 */
    public static void init() {}

    /** 所有吉他物品，包括旧版物品（用于客户端扩展注册等）。 */
    public static List<Item> allGuitarItems() {
        List<Item> out = new ArrayList<>();
        for (var d : GUITARS.values()) out.add(d.get());
        for (var d : ModRegistry.LEGACY_GUITARS) out.add(d.get());
        return Collections.unmodifiableList(out);
    }
}
