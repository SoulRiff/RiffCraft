package dev.riffcraft.audio.dsp;

/** 调音表的检测结果：音频线程写，渲染线程（HUD）读。 */
public final class TunerReadout {
    private TunerReadout() {}

    private static volatile float hz;
    private static volatile long updatedNanos;

    public static void set(float f) {
        hz = f;
        updatedNanos = System.nanoTime();
    }

    public static float hz() { return hz; }

    /** 最近 0.5 秒内有调音表在工作。 */
    public static boolean active() { return System.nanoTime() - updatedNanos < 500_000_000L; }
}
