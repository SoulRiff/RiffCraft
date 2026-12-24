package dev.riffcraft.ui;

/** 面板旋钮的手感与显示（纯逻辑）。 */
public final class KnobMath {
    private KnobMath() {}

    /** 上下拖动：往上 200 像素 = 从 0 转到满。 */
    public static float drag(float value, double dyPixels) {
        return clamp((float) (value - dyPixels / 200.0));
    }

    /** 滚轮：每格 1%。 */
    public static float scroll(float value, double clicks) {
        return clamp((float) (value + clicks * 0.01));
    }

    /** 指针角度（度）：0 → −135°（左下），1 → +135°（右下），0.5 → 正上方。 */
    public static float angleDeg(float value) {
        return -135f + 270f * clamp(value);
    }

    /** 旋钮帧条里该用第几格（0 = 最小，count − 1 = 最大）。 */
    public static int frame(float value, int count) {
        return Math.round(clamp(value) * (count - 1));
    }

    /** 音箱习惯的 0–10 刻度读数。 */
    public static String dial(float value) {
        float v = clamp(value) * 10f;
        return v >= 9.995f ? "10" : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /** 面板放大倍数：整数倍（像素不糊），左右各留 20，上下留 reservedH 给标题和按钮；2–6 倍。 */
    public static int scale(int cropW, int cropH, int screenW, int screenH, int reservedH) {
        int s = Math.min((screenW - 40) / Math.max(1, cropW), (screenH - reservedH) / Math.max(1, cropH));
        return Math.max(2, Math.min(6, s));
    }

    private static float clamp(float v) {
        return sanitize(v);
    }

    /** 旋钮值收进 0..1；NaN（坏包或坏存档）当 0。 */
    public static float sanitize(float v) {
        if (Float.isNaN(v)) return 0f;
        return Math.max(0f, Math.min(1f, v));
    }
}
