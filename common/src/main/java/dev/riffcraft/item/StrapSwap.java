package dev.riffcraft.item;

/**
 * 背带装/换/取（物品栏里像收纳袋一样右键操作），纯逻辑。颜色类型泛型：运行时是 DyeColor。
 * 光标拿背带右键吉他：装上（数量 −1）；原来有背带时，光标只剩这一条 → 旧的换到光标上，否则旧的放回物品栏。
 * 光标为空右键带背带的吉他：取下到光标上。
 */
public final class StrapSwap {
    private StrapSwap() {}

    public record Result<T>(T newGuitarStrap, T toCursor, int cursorCountAfter, T toInventory, boolean changed) {}

    public static <T> Result<T> swap(T current, T cursor, int cursorCount) {
        if (cursor != null && cursorCount > 0) {
            int after = cursorCount - 1;
            if (current == null) return new Result<>(cursor, null, after, null, true);
            return after == 0 ? new Result<>(cursor, current, 0, null, true) : new Result<>(cursor, null, after, current, true);
        }
        if (cursor == null && current != null) return new Result<>(null, current, 0, null, true);
        return new Result<>(current, null, cursorCount, null, false);
    }
}
