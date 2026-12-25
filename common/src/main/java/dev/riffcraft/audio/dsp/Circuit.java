package dev.riffcraft.audio.dsp;

import java.util.ArrayList;
import java.util.List;

/**
 * 照电路图搭的实时电路（改进节点法 + 梯形积分）：电阻、电容、理想运放、压控电流源，外加最多一处非线性（一对二极管）。
 * 搭好后把网络约化成很小的状态方程，每个采样只做几次乘加；二极管用牛顿法解，所以滤波和削波会像真电路那样互相影响。
 * 节点 0 是地，节点 1 是输入。只算交流信号，偏置电压都当作地。
 */
final class Circuit {
    private record Part(char kind, int a, int b, int c, int d, double v) {}

    private final double dt;
    private final List<Part> parts = new ArrayList<>();
    private int nodes = 2, outNode, dA = -1, dB;
    private double isP, isN, vtP, vtN;

    private int nc;
    private double[] s = new double[0], cIn, cNl, pS, oS, g2;
    private double[][] cS;
    private double pIn, k, oIn, oNl;
    private double[] flat = new double[0], tmp = new double[0];

    Circuit(double sampleRate) { dt = 1 / sampleRate; }

    /** 清掉元件重搭（旋钮变了）；电容里的电荷保留，所以转旋钮不会爆音。 */
    Circuit begin() {
        parts.clear();
        nodes = 2;
        dA = -1;
        return this;
    }

    private void use(int... ns) { for (int n : ns) nodes = Math.max(nodes, n + 1); }

    Circuit r(int a, int b, double ohms) { use(a, b); parts.add(new Part('R', a, b, 0, 0, Math.max(ohms, 1e-1))); return this; }

    Circuit c(int a, int b, double farads) { use(a, b); parts.add(new Part('C', a, b, 0, 0, farads)); return this; }

    /** 理想运放：同相、反相、输出。 */
    Circuit op(int plus, int minus, int out) { use(plus, minus, out); parts.add(new Part('O', plus, minus, out, 0, 0)); return this; }

    /** 压控电流源：电流 gm·(v(cp) − v(cn)) 从 a 流向 b。 */
    Circuit gm(int a, int b, int cp, int cn, double gm) { use(a, b, cp, cn); parts.add(new Part('G', a, b, cp, cn, gm)); return this; }

    /** 反并联二极管对：正向（a→b）与反向各自的饱和电流和 n·Vt。 */
    Circuit diodes(int a, int b, double isP, double vtP, double isN, double vtN) {
        use(a, b);
        dA = a; dB = b;
        this.isP = isP; this.vtP = vtP; this.isN = isN; this.vtN = vtN;
        return this;
    }

    Circuit build(int out) {
        outNode = out;
        int extra = 1;
        nc = 0;
        for (Part p : parts) { if (p.kind == 'O') extra++; if (p.kind == 'C') nc++; }
        int nv = nodes - 1, n = nv + extra;
        double[][] m = new double[n][n];
        int row = nv;
        m[row][0] = 1; m[0][row] = 1;                       // 输入电压源接在节点 1
        int src = row++;
        g2 = new double[nc];
        int[][] cn = new int[nc][];
        int ci = 0;
        for (Part p : parts) {
            switch (p.kind) {
                case 'R' -> stamp(m, p.a, p.b, 1 / p.v);
                case 'C' -> { double g = 2 * p.v / dt; stamp(m, p.a, p.b, g); g2[ci] = 2 * g; cn[ci++] = new int[]{p.a, p.b}; }
                case 'G' -> { add(m, p.a, p.c, p.v); add(m, p.a, p.d, -p.v); add(m, p.b, p.c, -p.v); add(m, p.b, p.d, p.v); }
                default -> {
                    if (p.a > 0) m[row][p.a - 1] += 1;
                    if (p.b > 0) m[row][p.b - 1] -= 1;
                    m[p.c - 1][row] = 1;
                    row++;
                }
            }
        }
        double[][] inv = invert(m);
        if (s.length != nc) { s = new double[nc]; tmp = new double[nc]; }
        cIn = new double[nc]; cNl = new double[nc]; pS = new double[nc]; oS = new double[nc];
        cS = new double[nc][nc];
        for (int i = 0; i < nc; i++) {
            cIn[i] = at(inv, cn[i][0], src) - at(inv, cn[i][1], src);
            for (int j = 0; j < nc; j++) cS[i][j] = inj(inv, cn[i][0], cn[j]) - inj(inv, cn[i][1], cn[j]);
            oS[i] = inj(inv, outNode, cn[i]);
        }
        oIn = at(inv, outNode, src);
        if (dA >= 0) {
            int[] dn = {dA, dB};
            pIn = at(inv, dA, src) - at(inv, dB, src);
            k = inj(inv, dA, dn) - inj(inv, dB, dn);
            oNl = -inj(inv, outNode, dn);
            for (int i = 0; i < nc; i++) {
                pS[i] = inj(inv, dA, cn[i]) - inj(inv, dB, cn[i]);
                cNl[i] = -(inj(inv, cn[i][0], dn) - inj(inv, cn[i][1], dn));
            }
        }
        if (dA >= 0) {
            tabP = table(1, tabP);
            tabN = isP == isN && vtP == vtN ? tabP : table(-1, tabN);
            double q0 = Double.longBitsToDouble(BASE << (52 - PER));
            slopeP = tabP[0] / q0;
            slopeN = tabN[0] / q0;
        }
        flat = new double[nc * (nc + 2)];
        for (int i = 0, at = 0; i < nc; i++, at += nc + 2) {
            flat[at] = g2[i] * cIn[i];
            flat[at + 1] = g2[i] * cNl[i];
            for (int j = 0; j < nc; j++) flat[at + 2 + j] = g2[i] * cS[i][j] - (i == j ? 1 : 0);
        }
        return this;
    }

    private static void stamp(double[][] m, int a, int b, double g) { add(m, a, a, g); add(m, b, b, g); add(m, a, b, -g); add(m, b, a, -g); }

    private static void add(double[][] m, int r, int c, double v) { if (r > 0 && c > 0) m[r - 1][c - 1] += v; }

    private static double at(double[][] inv, int node, int col) { return node == 0 ? 0 : inv[node - 1][col]; }

    /** 从 b 端抽出、注入 a 端的单位电流在 node 上产生的电压。 */
    private static double inj(double[][] inv, int node, int[] ab) {
        if (node == 0) return 0;
        return (ab[0] > 0 ? inv[node - 1][ab[0] - 1] : 0) - (ab[1] > 0 ? inv[node - 1][ab[1] - 1] : 0);
    }

    private static double[][] invert(double[][] a) {
        int n = a.length;
        double[][] m = new double[n][2 * n];
        for (int i = 0; i < n; i++) { System.arraycopy(a[i], 0, m[i], 0, n); m[i][n + i] = 1; }
        for (int c = 0; c < n; c++) {
            int p = c;
            for (int r = c + 1; r < n; r++) if (Math.abs(m[r][c]) > Math.abs(m[p][c])) p = r;
            double[] t = m[p]; m[p] = m[c]; m[c] = t;
            double d = m[c][c];
            if (Math.abs(d) < 1e-30) throw new IllegalStateException("singular circuit at " + c);
            for (int j = 0; j < 2 * n; j++) m[c][j] /= d;
            for (int r = 0; r < n; r++) {
                double f = m[r][c];
                if (r == c || f == 0) continue;
                for (int j = c; j < 2 * n; j++) m[r][j] -= f * m[c][j];
            }
        }
        double[][] out = new double[n][n];
        for (int i = 0; i < n; i++) System.arraycopy(m[i], n, out[i], 0, n);
        return out;
    }

    double process(double x) {
        final double[] s = this.s, f = flat;
        final int n = nc, w = nc + 2;
        double y = oIn * x, id = 0;
        for (int i = 0; i < n; i++) y += oS[i] * s[i];
        if (dA >= 0) {
            double p = pIn * x;
            for (int i = 0; i < n; i++) p += pS[i] * s[i];
            id = port(p);
            y += oNl * id;
        }
        // 梯形积分：下一个状态 = 2g·v − 本状态（系数已合并进 flat）
        final double[] t = tmp;
        for (int i = 0, at = 0; i < n; i++, at += w) {
            double v = f[at] * x + f[at + 1] * id;
            for (int j = 0; j < n; j++) v += f[at + 2 + j] * s[j];
            t[i] = v < 1e-25 && v > -1e-25 ? 0 : v;
        }
        tmp = s;
        this.s = t;
        return y;
    }

    // 二极管支路的电流只取决于 p，所以搭电路时先解好列成表：每个倍频程 64 点，下标直接取自浮点数的位，不用算对数。
    private static final int PER = 6, LOW = -14, HIGH = 12, SIZE = (HIGH - LOW) << PER;
    private static final long BASE = (long) (1023 + LOW) << PER;
    private double[] tabP = new double[0], tabN = tabP;
    private double slopeP, slopeN;

    private double[] table(double sign, double[] old) {
        double[] t = old.length == SIZE + 1 && (sign > 0 || old != tabP) ? old : new double[SIZE + 1];
        for (int i = 0; i <= SIZE; i++) t[i] = Math.abs(solve(sign * Double.longBitsToDouble((BASE + i) << (52 - PER))));
        return t;
    }

    private double port(double p) {
        double q = Math.abs(p);
        boolean neg = p < 0;
        long bits = Double.doubleToRawLongBits(q);
        int i = (int) ((bits >>> (52 - PER)) - BASE);
        double c;
        if (i < 0) c = q * (neg ? slopeN : slopeP);
        else {
            double[] t = neg ? tabN : tabP;
            if (i >= SIZE) { i = SIZE - 1; c = t[SIZE]; }
            else {
                double f = (bits & ((1L << (52 - PER)) - 1)) * (1.0 / (1L << (52 - PER)));
                c = t[i] + (t[i + 1] - t[i]) * f;
            }
        }
        return neg ? -c : c;
    }

    /** 解 v + k·i(v) = p，返回电流 i。起点取解的上界，凸函数上牛顿法单调收敛，不会发散。 */
    private double solve(double p) {
        boolean neg = p < 0;
        double q = Math.abs(p), is = neg ? isN : isP, vt = neg ? vtN : vtP, isr = neg ? isP : isN, vtr = neg ? vtP : vtN;
        if (q < 1e-12) return 0;
        double v = q;
        if (q > 2 * vt) v = Math.min(q, vt * Math.log(1 + (q + k * (is + isr)) / (k * is)));
        boolean same = vt == vtr;
        for (int it = 0; it < 8; it++) {
            double e = Math.exp(v / vt), b = isr * (same ? 1 / e : Math.exp(-v / vtr));
            e *= is;
            double dv = (v + k * (e - is - b + isr) - q) / (1 + k * (e / vt + b / vtr));
            v -= dv;
            if (dv < 2e-6 && dv > -2e-6) break;
        }
        double i;
        i = (q - v) / k;
        return neg ? -i : i;
    }

    void reset() { java.util.Arrays.fill(s, 0); }

    /** 小信号幅频（dB），给测试和调试用：用冲激响应算。 */
    static double gainDb(java.util.function.DoubleUnaryOperator proc, double sr, double hz) {
        int n = (int) (sr * .25), from = n / 2;
        double re = 0, im = 0, w = 2 * Math.PI * hz / sr;
        int len = (int) (Math.max(1, Math.floor((n - from) * hz / sr)) * sr / hz);
        for (int i = 0; i < from + len; i++) {
            double y = proc.applyAsDouble(1e-4 * Math.sin(w * i));
            if (i >= from) { re += y * Math.cos(w * i); im += y * Math.sin(w * i); }
        }
        return 20 * Math.log10(2 * Math.hypot(re, im) / len / 1e-4);
    }
}
