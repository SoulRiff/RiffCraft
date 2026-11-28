package dev.riffcraft.block;

/** 吉他展示方块（三脚架、墙挂、展示柜）的交互规则，纯逻辑。 */
public final class DisplayRules {
    private DisplayRules() {}

    public enum Action { PLACE, TAKE, NONE }

    /** 空的 + 手拿吉他 → 放上；有琴 + 空手 → 取回；其余什么都不做。 */
    public static Action decide(boolean hasGuitar, boolean handIsGuitar, boolean handEmpty) {
        if (!hasGuitar && handIsGuitar) return Action.PLACE;
        if (hasGuitar && handEmpty) return Action.TAKE;
        return Action.NONE;
    }

    /** 方块真的变成了别的方块（拆掉、炸掉）才掉出吉他；只是方块状态变化（如朝向）不掉。 */
    public static boolean dropOnRemove(boolean sameBlockAfter) {
        return !sameBlockAfter;
    }

    /** 展示柜另一半相对这一半的 y 偏移：上半 → −1，下半 → +1。 */
    public static int otherHalf(boolean upper) {
        return upper ? -1 : 1;
    }
}
