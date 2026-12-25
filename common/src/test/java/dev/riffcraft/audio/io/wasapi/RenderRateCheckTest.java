package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 独占渲染"声卡取得太慢"检查（纯逻辑，假时钟）：监视线程每 100 ms 喂一次累计帧数。 */
class RenderRateCheckTest {
    static final long S = 1_000_000_000L, T0 = 50 * S;
    static final double RATE = 44100;

    interface Frames { double at(double s); }

    static double run(RenderRateCheck c, double seconds, Frames f) {
        for (int i = 0; i <= (int) Math.round(seconds * 10); i++)
            if (c.sample(T0 + i * S / 10, (long) f.at(i / 10.0))) return i / 10.0;
        return -1;
    }

    /** 实测 Ampero II Stomp：133 帧每 3.685 ms 才取一次，只有 82%。约 3.3 s 触发，只报一次。 */
    @Test void ampero133FramesTrips() {
        RenderRateCheck c = new RenderRateCheck(T0, RATE);
        double t = run(c, 15, s -> Math.floor(s / 0.003685) * 133);
        assertTrue(t > 3 && t < 3.6, "tripped at " + t);
        assertEquals(0.82, c.ratio(), 0.01);
        assertFalse(c.sample(T0 + 60 * S, 0));
    }

    /** 弹了很久之后才开始变慢，也要发现。 */
    @Test void tripsLateInTheStream() {
        double t = run(new RenderRateCheck(T0, RATE), 1300, s -> RATE * (s < 1200 ? s : 1200 + (s - 1200) * 0.82));
        assertTrue(t > 1200 && t < 1205, "tripped at " + t);
    }

    /** 正常的流：按整块取、时钟差 0.3%，不触发。 */
    @Test void healthyStreamsDoNotTrip() {
        for (int block : new int[]{133, 221, 441})
            for (double clock : new double[]{0.997, 1, 1.003})
                assertEquals(-1, run(new RenderRateCheck(T0, RATE), 60, s -> Math.floor(s * RATE * clock / block) * block), block + " " + clock);
    }

    /** 单次卡顿（50 ms ~ 1 s，落在窗口中间或跨窗口边界都试）不触发。 */
    @Test void singleHitchesDoNotTrip() {
        for (double len : new double[]{0.05, 0.15, 0.3, 0.6, 1})
            for (int k = 0; k < 20; k++) {
                double a = 2 + k * 0.05;
                assertEquals(-1, run(new RenderRateCheck(T0, RATE), 20, s -> RATE * (s < a ? s : Math.max(a, s - len))), len + " s at " + a);
            }
    }

    /** 监视线程停过（系统休眠）：那个长窗口不算。 */
    @Test void aSleepingMonitorDoesNotCount() {
        RenderRateCheck c = new RenderRateCheck(T0, RATE);
        assertEquals(-1, run(c, 5, s -> s * RATE));
        assertFalse(c.sample(T0 + 60 * S, (long) (6 * RATE)));
        assertFalse(c.sample(T0 + 61 * S, (long) (7 * RATE)));
        assertFalse(c.sample(T0 + 62 * S, (long) (8 * RATE)));
    }
}
