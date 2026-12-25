package dev.riffcraft.audio.dsp;

/** 环形延迟线的小数延迟读取（三次埃尔米特插值，高频损失比线性插值小得多）。 */
final class Lines {
    private Lines() {}

    /** 读出 d 个样本以前的值；w 是刚写入的位置，d 要在 1 到长度 − 3 之间。 */
    static double read(float[] b, int w, double d) {
        int len = b.length, k = (int) d;
        double f = d - k;
        int i1 = w - k;
        if (i1 < 0) i1 += len;
        int i0 = i1 + 1 == len ? 0 : i1 + 1, i2 = i1 == 0 ? len - 1 : i1 - 1, i3 = i2 == 0 ? len - 1 : i2 - 1;
        double a = b[i0], c = b[i1], e = b[i2], g = b[i3];
        double c1 = .5 * (e - a), c2 = a - 2.5 * c + 2 * e - .5 * g, c3 = .5 * (g - a) + 1.5 * (c - e);
        return ((c3 * f + c2) * f + c1) * f + c;
    }
}
