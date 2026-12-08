package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 独占爆音看门狗（纯逻辑，假时钟）：监视线程每 100 ms 喂一次累计计数。 */
class ExclusiveWatchdogTest {
    static final long MS = 1_000_000L, S = 1_000_000_000L;
    static final long T0 = 50 * S;
    /** 3 ms 独占周期（48 kHz 144 帧）：每秒 333.3 个渲染周期。 */
    static final double P3 = 1000.0 / 3;

    /** 计数随时间的函数（累计值）。 */
    interface Counts { long at(double s); }

    /** 每 100 ms 喂一次，返回触发时刻（秒，相对 T0），没触发返回 -1。 */
    static double run(ExclusiveWatchdog w, double seconds, Counts glitches, Counts underruns, double periodsPerS) {
        for (int i = 0; i <= (int) Math.round(seconds * 10); i++) {
            double t = i / 10.0;
            if (w.sample(T0 + (long) (t * S), glitches.at(t), underruns.at(t), (long) Math.floor(t * periodsPerS))) return t;
        }
        return -1;
    }

    /** 实测 iVCam 独占：15 s 内 glitches(real)=2095、underruns=3071，3 ms 周期。第一个完整 3 秒窗口（约 4 s）就该触发，不晚于 4.5 s。 */
    @Test
    void tripsOnTheIvcamLikeRate() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        double t = run(w, 15, s -> (long) (s * 2095 / 15), s -> (long) (s * 3071 / 15), P3);
        assertTrue(t > 0 && t < 4.5, "tripped at " + t);
        assertTrue(w.tripped());
        assertTrue(w.windowGlitches() > 0 && w.windowUnderruns() > 0);
        assertTrue(w.windowPeriods() > 0);
        assertTrue(w.windowSeconds() >= 3.0 && w.windowSeconds() <= 4.0, "full window " + w.windowSeconds());
        // 只报一次
        assertFalse(w.sample(T0 + 20 * S, 99999, 99999, 99999));
    }

    /** 3 次孤立的 glitch 分散在 10 秒里（GC 停顿、偶尔一下）：不触发。 */
    @Test
    void sparseHitchesDoNotTrip() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        double t = run(w, 10, s -> (s >= 2 ? 1 : 0) + (s >= 5 ? 1 : 0) + (s >= 8 ? 1 : 0), s -> 0, P3);
        assertEquals(-1, t);
        assertFalse(w.tripped());
    }

    /** 一次较长的 GC 停顿：一下子 1 个 glitch + 6 个欠载（闸门重新攒余量的连锁），之后干净：不触发，长周期也不。 */
    @Test
    void oneGcPauseBurstDoesNotTrip() {
        for (double periods : new double[]{P3, 100, 50}) {   // 3 ms、10 ms、20 ms 周期
            ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
            double t = run(w, 10, s -> s >= 4 ? 1 : 0, s -> s >= 4 ? 6 : 0, periods);
            assertEquals(-1, t, "periods/s " + periods);
        }
    }

    /** 偶尔一下但持续：每秒 1.5 个（3 秒窗口 4~5 个，3 ms 周期下 < 2%）：不触发。 */
    @Test
    void occasionalSustainedHitchesDoNotTrip() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        assertEquals(-1, run(w, 30, s -> (long) (s * 1.5), s -> 0, P3));
    }

    /** 开头 1 秒（0.8 s 独占采集静音保持 + 预填、闸门攒余量）里再多的欠载都不算。 */
    @Test
    void noTripDuringTheGracePeriod() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        double t = run(w, 10, s -> s < 0.95 ? (long) (s * 200) : 190, s -> s < 0.95 ? (long) (s * 400) : 380, P3);
        assertEquals(-1, t);
    }

    /** 绝对数：3 秒窗口里 ≥ 20 个事件就触发（3 ms 周期下正好也是 2%）。 */
    @Test
    void twentyEventsInThreeSecondsTrip() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        double t = run(w, 10, s -> 0, s -> (long) (s * 7), P3);
        assertTrue(t > 0, "7/s sustained should trip");
    }

    /** 比例：10 ms 周期（3 秒 300 个周期）每秒 3 个 = 3%，不到 20 个也触发；每秒 1.5 个（1.5%）不触发。 */
    @Test
    void rateRuleTripsOnLongPeriods() {
        ExclusiveWatchdog a = new ExclusiveWatchdog(T0);
        assertTrue(run(a, 10, s -> (long) (s * 3), s -> 0, 100) > 0);
        assertTrue(a.windowGlitches() + a.windowUnderruns() < ExclusiveWatchdog.MAX_EVENTS);
        ExclusiveWatchdog b = new ExclusiveWatchdog(T0);
        assertEquals(-1, run(b, 10, s -> (long) (s * 1.5), s -> 0, 100));
    }

    /** 不规则的喂入间隔（监视线程被耽搁）也照样工作；同一时刻重复喂不算新窗口。 */
    @Test
    void irregularPollingStillTrips() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        long[] ts = {0, 300, 700, 700, 1900, 2000, 3500, 3500, 4600, 6100, 7200};
        boolean trip = false;
        for (long t : ts) trip |= w.sample(T0 + t * MS, t / 10, t / 10, t / 3);   // 每秒 100 + 100 个事件
        assertTrue(trip);
    }

    /**
     * 终审 I1：JAM BUDDY 启动时有 7 个欠载。旧逻辑 0.5 s 定基线、1.5 s 用 1 秒窗口评估（比例规则只要 8 个），
     * 7 个欠载落在基线之后再加 1 个 GC 小卡顿就误触发、永久锁定（22 → 55 ms）。现在：基线在 1 s，
     * 且只在有完整 3 秒窗口时评估。
     */
    @Test
    void startupUnderrunsStraddlingTheBaselinePlusOneEventDoNotTrip() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        // 0.6..1.2 s 每 0.1 s 一个欠载（7 个，跨过 1 s 的基线），1.4 s 一个真 glitch
        double t = run(w, 15, s -> s >= 1.4 ? 1 : 0, s -> Math.max(0, Math.min(7, (long) Math.floor((s - 0.6) * 10 + 1e-9) + 1)), P3);
        assertEquals(-1, t);
        assertFalse(w.tripped());
    }

    /** 终审 I1：t = 1 s 的一次 GC 停顿（1 glitch + 6 欠载）再加 1 个零星事件：不触发。 */
    @Test
    void gcBurstAtOneSecondPlusAStrayDoesNotTrip() {
        for (double at : new double[]{1.0, 1.05, 1.1}) {
            ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
            double t = run(w, 15, s -> (s >= at ? 1 : 0) + (s >= 1.3 ? 1 : 0), s -> s >= at ? 6 : 0, P3);
            assertEquals(-1, t, "burst at " + at);
        }
    }

    /** 宽限期改到 1 s，且第一次评估要有完整 3 秒窗口：没有比 4 s 更早的评估。 */
    @Test
    void firstEvaluationNeedsAFullWindowPastTheGrace() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        double t = run(w, 15, s -> (long) (s * 1000), s -> (long) (s * 1000), P3);
        assertTrue(t >= 4.0 && t < 4.5, "tripped at " + t);
        assertTrue(w.windowSeconds() >= 3.0, "window " + w.windowSeconds());
    }

    /** 终审 I2（裁定：只在流开始后 15 s 内评估）：20 分钟时开始持续爆音也不触发（不会写入锁定）。 */
    @Test
    void doesNotEvaluateAfterTheFirstFifteenSeconds() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        assertEquals(-1, run(w, 10, s -> 0, s -> 0, P3), "clean start");
        long bad = 0;
        for (int i = 0; i <= 100; i++) {   // 20 分钟起 10 秒的 iVCam 级速率
            long now = T0 + 1200 * S + i * 100 * MS;
            bad += 60;
            assertFalse(w.sample(now, bad, bad, (long) ((now - T0) / 1e9 * P3)), "evaluated at 20 min + " + i * 100 + " ms");
        }
        assertFalse(w.tripped());
        // 15 s 以内的触发照常
        ExclusiveWatchdog e = new ExclusiveWatchdog(T0);
        double t = run(e, 15, s -> s < 9 ? 0 : (long) ((s - 9) * 300), s -> 0, P3);
        assertTrue(t > 9 && t <= 15, "early trip at " + t);
    }
}
