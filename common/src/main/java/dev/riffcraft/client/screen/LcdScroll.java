package dev.riffcraft.client.screen;

/** 液晶屏上放不下的一行字怎么滚（纯计算）：开头停一会儿 → 匀速滚到末尾 → 停一会儿 → 从头再来。 */
final class LcdScroll {
    private LcdScroll() {}

    static final int HOLD_MS = 1500, MS_PER_PIXEL = 35;

    /** 此刻往左移几个像素；over = 文字比屏幕宽多少（放得下时传 0 或负数，返回 0）。 */
    static int offset(int over, long nowMs) {
        if (over <= 0) return 0;
        long travel = (long) over * MS_PER_PIXEL;
        long t = Math.floorMod(nowMs, HOLD_MS * 2L + travel);
        return (int) Math.min(over, Math.max(0, t - HOLD_MS) / MS_PER_PIXEL);
    }
}
