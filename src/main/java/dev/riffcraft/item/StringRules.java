package dev.riffcraft.item;

/**
 * 琴弦耐久（纯逻辑）：剩余寿命按"实际出声的演奏秒数"算，满 3600（约 1 小时）。
 * null = 没上弦；0 = 磨断（服务器会把它变回没上弦）。
 */
public final class StringRules {
    private StringRules() {}

    public static final int MAX_LIFE = 3600;

    public static int wear(int remaining, int seconds) {
        return Math.max(0, remaining - seconds);
    }

    public static boolean playable(Integer remaining) {
        return remaining != null && remaining > 0;
    }

    /** 只有真在弹（演奏中、电平 > 0）时才磨损。 */
    public static boolean wearsNow(boolean playing, int level) {
        return playing && level > 0;
    }

    public static boolean barVisible(Integer remaining) {
        return remaining != null && remaining < MAX_LIFE;
    }

    /** 物品栏耐久条宽度（原版满条 13 像素）。 */
    public static int barWidth(int remaining) {
        return Math.round(13f * Math.max(0, Math.min(MAX_LIFE, remaining)) / MAX_LIFE);
    }

    public static int percent(int remaining) {
        return Math.round(100f * Math.max(0, Math.min(MAX_LIFE, remaining)) / MAX_LIFE);
    }
}
