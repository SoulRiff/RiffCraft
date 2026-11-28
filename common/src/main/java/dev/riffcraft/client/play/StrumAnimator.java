package dev.riffcraft.client.play;

/** 拨弦动画：输入电平越大，右臂摆动越大越快；静音时手停在弦上方。纯计算。 */
public final class StrumAnimator {
    public static final float REST = -0.35f;

    private StrumAnimator() {}

    public static float armPitch(float level, double timeSeconds) {
        if (level < 0.02f) return REST;
        float k = Math.min(1f, level * 3f);
        float amplitude = 0.12f + 0.33f * k;
        float rate = 3f + 5f * k;
        return REST + amplitude * (float) Math.sin(2 * Math.PI * rate * timeSeconds);
    }
}
