package dev.riffcraft.jam.song;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.StringRules;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * 录音时手里吉他的外观（{@link TrackMeta} 的 guitarId / color / strapColor / strung 四个字段）与吉他物品之间的双向映射：
 * 正向（物品 → 外观）给录音（RecordClient）用，反向（外观 → 物品）给投影构造手里的琴用，两边互为逆映射。
 * {@link #forward} / {@link #stackSpec} 是纯函数（测试不需要注册表）；{@link #of(ItemStack)} / {@link #toStack()} 是接注册表的薄封装。
 */
public record GuitarLook(String guitarId, int color, int strapColor, boolean strung) {
    /** 没拿吉他。 */
    public static final GuitarLook NONE = new GuitarLook("", 0, -1, false);

    public GuitarLook {
        guitarId = guitarId == null ? "" : guitarId;
    }

    /**
     * 纯函数，正向：id = 吉他物品注册名（"" = 没拿吉他）；legacy = 旧式吉他（没有 GuitarEntry）；colors = GuitarEntry.colors()；
     * strapId = 背带的 DyeColor id（−1 = 没背带）；hasStrings = 物品上有琴弦组件（不管还剩多少寿命）。
     */
    public static GuitarLook forward(String id, boolean legacy, int[] colors, int strapId, boolean hasStrings) {
        if (id == null || id.isEmpty()) return NONE;
        int color = !legacy && colors != null && colors.length > 0 ? colors[0] : 0;
        return new GuitarLook(id, color, validStrap(strapId) ? strapId : -1, legacy || hasStrings);
    }

    /** 反向要在物品上设的东西：物品 id、背带颜色（−1 = 不设）、是否设琴弦组件（旧式吉他天生有弦，不设）。color 由物品本身决定。 */
    public record StackSpec(String itemId, int strapId, boolean setStrings) {}

    /** 纯函数，反向：legacy = guitarId 对应的物品是旧式吉他。 */
    public StackSpec stackSpec(boolean legacy) {
        return new StackSpec(guitarId, validStrap(strapColor) ? strapColor : -1, strung && !legacy);
    }

    /** 从音轨元数据取外观。 */
    public static GuitarLook of(TrackMeta m) {
        return new GuitarLook(m.guitarId(), m.color(), m.strapColor(), m.strung());
    }

    /** 正向（接注册表）：stack 为录音者手里的吉他（没有为 EMPTY）。 */
    public static GuitarLook of(ItemStack g) {
        if (g.isEmpty() || !(g.getItem() instanceof GuitarItem gi)) return NONE;
        DyeColor strap = g.get(ModRegistry.STRAP.get());
        return forward(BuiltInRegistries.ITEM.getKey(g.getItem()).toString(), gi.isLegacy(),
                gi.entry() == null ? null : gi.entry().colors(), strap == null ? -1 : strap.getId(),
                g.has(ModRegistry.STRINGS.get()));
    }

    /** 反向（接注册表）：投影手里的琴。没拿琴、或这把琴的物品在本机不存在（附属包没装）时为 EMPTY。 */
    public ItemStack toStack() {
        if (guitarId.isEmpty()) return ItemStack.EMPTY;
        ResourceLocation rl = ResourceLocation.tryParse(guitarId);
        Item item = rl == null ? null : BuiltInRegistries.ITEM.getOptional(rl).orElse(null);
        if (!(item instanceof GuitarItem gi)) return ItemStack.EMPTY;
        StackSpec s = stackSpec(gi.isLegacy());
        ItemStack st = new ItemStack(item);
        if (s.strapId() >= 0) st.set(ModRegistry.STRAP.get(), DyeColor.byId(s.strapId()));
        if (s.setStrings()) st.set(ModRegistry.STRINGS.get(), StringRules.MAX_LIFE);
        return st;
    }

    private static boolean validStrap(int id) { return id >= 0 && id < 16; }
}
