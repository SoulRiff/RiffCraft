package dev.riffcraft.test;

import java.time.Instant;

/**
 * 两个 JVM 共用的微秒墙钟。类初始化时用 {@link Instant#now()}（JDK 21 在 macOS 上是 clock_gettime(CLOCK_REALTIME)，
 * 微秒精度）取一次锚点，之后用 {@link System#nanoTime()}（单调、纳秒）往前推：
 * epochMicros = 锚点墙钟 + (nanoTime − 锚点 nanoTime) / 1000。
 * 好处：音频线程里只做整数运算、不分配；同一台机器上两个进程的锚点都对着同一个系统墙钟，
 * 误差 = 两次取锚的微秒量化（≤ 1 µs）+ 单调钟相对墙钟的漂移（ppm 级，几分钟内 ≪ 1 ms）。
 */
public final class TestClock {
    private TestClock() {}

    private static final long ANCHOR_NANOS;
    private static final long ANCHOR_MICROS;

    static {
        Instant a = Instant.now();
        ANCHOR_NANOS = System.nanoTime();
        ANCHOR_MICROS = a.getEpochSecond() * 1_000_000L + a.getNano() / 1_000;
    }

    public static long epochMicros() { return toEpochMicros(System.nanoTime()); }

    /** 把某个 System.nanoTime() 值换成同一墙钟下的微秒。 */
    public static long toEpochMicros(long nanoTime) { return ANCHOR_MICROS + (nanoTime - ANCHOR_NANOS) / 1_000L; }
}
