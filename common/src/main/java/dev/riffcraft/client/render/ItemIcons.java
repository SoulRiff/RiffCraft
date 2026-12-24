package dev.riffcraft.client.render;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.PedalItem;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 物品栏图标：界面里画物品时换成 models/icon/&lt;物品&gt;.json（tools/gen_icons.py 生成），手里和世界里仍用原来的 3D 模型。
 * 3D 吉他整把缩进 16 像素的格子只剩一条线，所以界面要单独一套。没有图标的物品（附属模组、其他模组）原样返回。
 * 两个加载器各有一个 mixin 在 GuiGraphics.renderItem 取完模型后调用 {@link #swap}。
 */
public final class ItemIcons {
    private ItemIcons() {}

    private static volatile Set<ResourceLocation> known = Set.of();

    /** 模型重载时由 {@link PartModels} 告知现有哪些图标。 */
    static void setKnown(Collection<ResourceLocation> modelIds) {
        known = modelIds.stream().filter(id -> id.getPath().startsWith("icon/")).collect(Collectors.toUnmodifiableSet());
    }

    /** 这件物品用哪个图标：有当前状态（{@link #state}）的那张就用它，否则用普通的。没有图标返回 null。 */
    static @Nullable ResourceLocation pick(ResourceLocation item, @Nullable String state, Predicate<ResourceLocation> exists) {
        ResourceLocation id = item.withPrefix("icon/");
        if (state != null && exists.test(id.withSuffix(state))) return id.withSuffix(state);
        return exists.test(id) ? id : null;
    }

    /** 状态后缀：开着的效果器 _on（灯亮），上了弦的吉他 _strung；没上弦或弦磨断了用默认图（弦枕边翘着一截断弦）。 */
    private static @Nullable String state(ItemStack stack) {
        if (stack.getItem() instanceof GuitarItem) return GuitarItem.strung(stack) ? "_strung" : null;
        if (!(stack.getItem() instanceof PedalItem)) return null;
        var settings = PedalItem.settings(stack);
        return settings != null && settings.on() ? "_on" : null;
    }

    /** 这件物品有没有专门的图标（附属模组的吉他没有，要靠角标看出没上弦）。 */
    public static boolean has(ItemStack stack) {
        ResourceLocation item = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return item.getNamespace().equals(RiffCraft.MODID) && pick(item, null, known::contains) != null;
    }

    public static BakedModel swap(ItemStack stack, BakedModel original) {
        if (stack.isEmpty()) return original;
        ResourceLocation item = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!item.getNamespace().equals(RiffCraft.MODID)) return original;
        ResourceLocation id = pick(item, state(stack), known::contains);
        return id == null ? original : PartModels.get(id);
    }
}
