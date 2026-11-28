package dev.riffcraft.client.play;

/** 演奏的开始/停止规则：吉他在副手（左手），拨片在主手（右手）。纯逻辑，不依赖 Minecraft。 */
public final class PlayRules {
    private PlayRules() {}

    public enum Verdict { OK, NEED_PICK_IN_MAIN_HAND, GUITAR_MUST_BE_OFFHAND, NO_GUITAR, NEED_STRINGS }

    public static Verdict check(boolean mainIsPick, boolean mainIsGuitar, boolean offIsGuitar) {
        return check(mainIsPick, mainIsGuitar, offIsGuitar, true);
    }

    /** offStrung：副手的吉他上了弦（没上弦不能弹）。 */
    public static Verdict check(boolean mainIsPick, boolean mainIsGuitar, boolean offIsGuitar, boolean offStrung) {
        if (offIsGuitar) {
            if (!mainIsPick) return Verdict.NEED_PICK_IN_MAIN_HAND;
            return offStrung ? Verdict.OK : Verdict.NEED_STRINGS;
        }
        if (mainIsGuitar) return Verdict.GUITAR_MUST_BE_OFFHAND;
        return Verdict.NO_GUITAR;
    }

    public static boolean mustStop(boolean playing, Verdict v, boolean dead, boolean dimensionChanged) {
        return playing && (v != Verdict.OK || dead || dimensionChanged);
    }
}
