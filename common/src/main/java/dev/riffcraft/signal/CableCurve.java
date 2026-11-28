package dev.riffcraft.signal;

/** 连接线的形状：两端之间按抛物线下垂；碰到地面就贴着地面走（不穿进方块）。纯计算。 */
public final class CableCurve {
    /** 贴地时离地面的高度（格），刚好不和地面闪烁重叠。 */
    public static final double FLOOR_GAP = 0.03;

    private CableCurve() {}

    /** 位置 t（0～1）处的高度：两端线性插值，再减去中间最大为 sag 的下垂量。 */
    public static double y(double ya, double yb, double sag, double t) {
        return ya + (yb - ya) * t - sag * 4 * t * (1 - t);
    }

    /** floorTop = 这一点下方地面的顶面高度；没有地面时传负无穷。 */
    public static double onFloor(double y, double floorTop) {
        return Math.max(y, floorTop + FLOOR_GAP);
    }
}
