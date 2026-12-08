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

    /** 实测 iVCam 独占：15 s 内 glitches(real)=2095、underruns=3071，3 ms 周期。宽限期过后第一次评估就该触发。 */
    @Test
    void tripsOnTheIvcamLikeRate() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        double t = run(w, 15, s -> (long) (s * 2095 / 15), s -> (long) (s * 3071 / 15), P3);
        assertTrue(t > 0 && t <= 1.6, "tripped at " + t);
        assertTrue(w.tripped());
        assertTrue(w.windowGlitches() > 0 && w.windowUnderruns() > 0);
        assertTrue(w.windowPeriods() > 0);
        assertTrue(w.windowSeconds() > 0.5 && w.windowSeconds() <= 3.5, "window " + w.windowSeconds());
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

    /** 开头 0.5 秒（淡入、预填）里再多的欠载都不算。 */
    @Test
    void noTripDuringTheGracePeriod() {
        ExclusiveWatchdog w = new ExclusiveWatchdog(T0);
        double t = run(w, 10, s -> s < 0.45 ? (long) (s * 200) : 90, s -> s < 0.45 ? (long) (s * 400) : 180, P3);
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
        long[] ts = {0, 300, 700, 700, 1900, 2000, 3500};
        boolean trip = false;
        for (long t : ts) trip |= w.sample(T0 + t * MS, t / 10, t / 10, t / 3);   // 每秒 100 + 100 个事件
        assertTrue(trip);
    }
}
