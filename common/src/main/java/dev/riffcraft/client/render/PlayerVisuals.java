package dev.riffcraft.client.render;

/**
 * 唱机模型上会动的部分（纯逻辑，{@link RecordPlayerRenderer} 每帧算一次）：
 * <ul>
 * <li><b>唱盘</b>：33⅓ 转/分 = 每转 {@value #REV_MS} ms，角度只由"同步的服务器时刻 − 开始时刻"决定，
 *     所以后进来的、刚走近的玩家看到的角度和先在场的人一样（Review Focus 5）。没在放时由调用方保存上次的角度。</li>
 * <li><b>唱臂</b>：放上 / 抬起是纯视觉，按本机时间在 {@value #ARM_SWING_MS} ms 内 smoothstep 过渡，不需要同步。</li>
 * </ul>
 */
public final class PlayerVisuals {
    private PlayerVisuals() {}

    /** 33⅓ 转/分：一转 1800 ms。 */
    public static final long REV_MS = 1800;
    /** 唱臂放上 / 抬起的过渡时长。 */
    public static final long ARM_SWING_MS = 800;

    /** 唱盘角度 0..360（度，方向由渲染器决定）= floorMod(serverNow − startedAt, 1800) / 1800 · 360。开始时刻在将来（400 ms 提前量）时照样取模，不跳。 */
    public static float platterDeg(long startedAtServerMs, long serverNowMs) {
        return Math.floorMod(serverNowMs - startedAtServerMs, REV_MS) * 360f / REV_MS;
    }

    /**
     * 唱臂角度：状态变成 playing 后的 {@value #ARM_SWING_MS} ms 内从旧角度（restDeg / playDeg）smoothstep 过渡到新角度，
     * 之后停在新角度。changedAtClientMs、nowClientMs 是本机毫秒；时钟倒退（now &lt; changed）时当作刚变。
     */
    public static float armDeg(boolean playing, long changedAtClientMs, long nowClientMs, float restDeg, float playDeg) {
        float from = playing ? restDeg : playDeg, to = playing ? playDeg : restDeg;
        long dt = nowClientMs - changedAtClientMs;
        if (dt >= ARM_SWING_MS) return to;
        if (dt <= 0) return from;
        float t = dt / (float) ARM_SWING_MS;
        return from + (to - from) * (t * t * (3f - 2f * t));
    }
}
