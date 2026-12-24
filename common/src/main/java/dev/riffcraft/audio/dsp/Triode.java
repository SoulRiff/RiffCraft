package dev.riffcraft.audio.dsp;

/**
 * 一级 12AX7 共阴极放大：Koren 三极管方程沿负载线预先解成表，运行时查表。
 * 保留的动态：输入耦合电容 + 栅漏电阻、栅流（推过头时电容充电、偏置漂移、音头被"咬住"）、阴极电容（自偏压慢慢移动）。
 * 输出是板极交流电压（已反相回来：输入向上 → 输出向上，方便看）。
 */
final class Triode {
    private static final int N = 2048;
    private static final double LO = -14, HI = 14, STEP = (HI - LO) / (N - 1);

    /** 同样的电路只算一次表（建表约 2 毫秒，不能每次都在音频线程里算）。 */
    private static final java.util.concurrent.ConcurrentHashMap<java.util.List<Double>, double[][]> TABLES = new java.util.concurrent.ConcurrentHashMap<>();

    private final double[] ip, ig;
    private final double ra, rk, dtCc, dtCk, leak, ip0, vk0, lpA;
    private final boolean bypass;
    private double vc, vk, lp;

    /**
     * @param vb 供电电压；ra 板极电阻；rk 阴极电阻；ck 阴极旁路电容（0 = 没有）；rs 信号源内阻（栅流在它上面产生压降）；
     * @param cc 输入耦合电容；rg 栅漏电阻；lpHz 输入端米勒电容造成的高频衰减
     */
    Triode(double sr, double vb, double ra, double rk, double ck, double rs, double cc, double rg, double lpHz) {
        this.ra = ra;
        this.rk = rk;
        bypass = ck > 0;
        double dt = 1 / sr;
        dtCc = dt / cc;
        leak = 1 / rg;
        dtCk = bypass ? dt / ck : 0;
        lpA = 1 - Math.exp(-2 * Math.PI * lpHz * dt);
        double[][] t = TABLES.computeIfAbsent(java.util.List.of(vb, ra, rk, bypass ? 1.0 : 0.0, rs), k -> tables(vb, ra, rk, bypass, rs));
        ip = t[0];
        ig = t[1];
        vk0 = t[2][0];
        ip0 = look(ip, -vk0);
        reset();
    }

    private static double[][] tables(double vb, double ra, double rk, boolean bypass, double rs) {
        double lo = 0, hi = 8;                                // 静态工作点：vk = rk·ip(−vk)
        for (int i = 0; i < 26; i++) {
            double m = (lo + hi) / 2;
            if (plate(-m, vb - m, ra, 0) * rk > m) lo = m; else hi = m;
        }
        double vk0 = lo;
        double[] ip = new double[N], ig = new double[N];
        // 沿栅阴电压扫一遍，得到（信号源电压 u，板流，栅流），再按 u 均匀重采样
        int m = 500;
        double[] us = new double[m], is = new double[m], gs = new double[m];
        for (int i = 0; i < m; i++) {
            double x = i / (m - 1.0), vgk = -14 + 17 * (1 - (1 - x) * (1 - x));      // 靠近 0 V 处取密一点
            double c = plate(vgk, vb - (bypass ? vk0 : 0), ra, bypass ? 0 : rk);
            gs[i] = gridCurrent(vgk);
            is[i] = c;
            us[i] = vgk + rs * gs[i] + (bypass ? 0 : rk * c - vk0);
        }
        for (int i = 0, j = 0; i < N; i++) {
            double u = LO + i * STEP;
            while (j < m - 2 && us[j + 1] < u) j++;
            double f = Math.max(0, Math.min(1, (u - us[j]) / (us[j + 1] - us[j])));
            ip[i] = is[j] + (is[j + 1] - is[j]) * f;
            ig[i] = gs[j] + (gs[j + 1] - gs[j]) * f;
        }
        return new double[][]{ip, ig, {vk0}};
    }

    /** 给定栅阴电压，沿负载线求板流。 */
    private static double plate(double vgk, double vb, double ra, double rkSelf) {
        double lo = 0, hi = vb / ra;
        for (int i = 0; i < 26; i++) {
            double m = (lo + hi) / 2;
            if (koren(vgk, vb - (ra + rkSelf) * m) > m) lo = m; else hi = m;
        }
        return (lo + hi) / 2;
    }

    private static double koren(double vgk, double vpk) {
        if (vpk <= 0) return 0;
        double z = 600 * (1 / 100.0 + vgk / Math.sqrt(300 + vpk * vpk));
        double e = vpk / 600 * (z > 40 ? z : Math.log1p(Math.exp(z)));
        return 2 * Math.pow(e, 1.4) / 1060;
    }

    /** 栅极变正时像二极管一样吃电流。 */
    private static double gridCurrent(double vgk) {
        double z = (vgk + .1) / .12;
        return (z > 40 ? z : Math.log1p(Math.exp(z))) * .12 / 2200;
    }

    private static double look(double[] t, double u) {
        double p = (u - LO) / STEP;
        if (p <= 0) return t[0];
        if (p >= N - 1) return t[N - 1];
        int i = (int) p;
        double f = p - i;
        return t[i] + (t[i + 1] - t[i]) * f;
    }

    double process(double x) {
        lp += lpA * (x - lp);
        double in = lp - vc, u = in - vk;
        double i = look(ip, u), g = u > -1 ? look(ig, u) : 0;
        vc += dtCc * (in * leak + g);
        if (bypass) vk += dtCk * (i - vk / rk);
        return (i - ip0) * ra;
    }

    void reset() { vc = 0; vk = vk0; lp = 0; }
}
