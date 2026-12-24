package dev.riffcraft.client.render;

/**
 * 刻录机模型上会动的部分（纯逻辑，{@link DiscBurnerRenderer} 每帧算一次）：
 * <ul>
 * <li><b>唱盘</b>：刻录灯亮着时按 33⅓ 转/分转，角度 = 同步的服务器时刻 mod 1800 ms（不需要开始时刻），
 *     所以所有客户端看到的角度一样（Review Focus 5 / 预检 F17）。灯灭时由调用方停在上次的角度。</li>
 * <li><b>刻纹头</b>：目标位置 = progress / 4（0 = 最外圈，1 = 标签边），本机时间上按 {@value #HEAD_TAU_MS} ms 的时间常数
 *     指数平滑追上。纯视觉、不同步：进度灯（方块状态）本身各客户端一致，平滑只是让刻纹头不一格一格地跳。</li>
 * </ul>
 */
public final class BurnerVisuals {
    private BurnerVisuals() {}

    /** 33⅓ 转/分：一转 1800 ms（同 {@link PlayerVisuals#REV_MS}）。 */
    public static final long REV_MS = PlayerVisuals.REV_MS;
    /** 刻纹头平滑的时间常数（0.2 s）。 */
    public static final float HEAD_TAU_MS = 200f;

    /** 唱盘角度 0..360 = floorMod(serverNow, 1800) / 1800 · 360。 */
    public static float platterDeg(long serverNowMs) {
        return Math.floorMod(serverNowMs, REV_MS) * 360f / REV_MS;
    }

    /** 刻纹头的目标位置：progress / 4，夹到 0…1。 */
    public static float headTarget(int progress) {
        return Math.max(0f, Math.min(1f, progress / 4f));
    }

    /** 从 current 朝 target 走 dtMs 毫秒后的位置：target + (current − target)·e^(−dt/τ)；dt ≤ 0（时钟倒退）不动。 */
    public static float approach(float current, float target, long dtMs) {
        if (dtMs <= 0) return current;
        return target + (current - target) * (float) Math.exp(-dtMs / HEAD_TAU_MS);
    }
}
