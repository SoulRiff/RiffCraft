package dev.riffcraft.jam.client;

/**
 * 测试用的远程输出设备（OpenAL 式）：设备按 rate 帧/真实秒连续播放；输出线程在 {@link #pump} 时把队列补到 target 块，
 * 每块之前把这一块真正的出声提前量写进总线（setBlockLeadMicros），再 mix 一块 480 帧。
 * 第一次 pump 是冷启动：一口气排满 target 块，设备延迟之后开播。
 */
public final class FakeOutputDevice {
    public static final int BLOCK = 480;
    private final RemoteMix.Bus bus;
    private final double rate;
    private final long latencyNanos;
    private final int target;
    private final float[] out = new float[2 * 4 * BLOCK];
    /** 每次 mix 写多少帧（480 = OpenAL 一块；1440 = WASAPI 一次要 3 块）。 */
    public int writeFrames = BLOCK;
    private long playStart = Long.MIN_VALUE;
    private long mixed;
    /** 正在混的这一块在设备输出流里的第一帧（SourceTap 里用）。 */
    public long blockFrame;

    public FakeOutputDevice(RemoteMix.Bus bus, double framesPerSecond, long latencyNanos, int targetBlocks) {
        this.bus = bus;
        this.rate = framesPerSecond;
        this.latencyNanos = latencyNanos;
        this.target = targetBlocks;
    }

    /** 输出流第 frame 帧被听到的真实时刻（纳秒）。 */
    public long heardAt(long frame) { return playStart + Math.round(frame * 1e9 / rate); }

    /** 真实时刻 now 输出线程抽一次：补满队列。返回这次混了几块（一串）。 */
    public int pump(long now) {
        if (playStart == Long.MIN_VALUE) playStart = now + latencyNanos;
        double played = Math.max(0, (now - playStart) * rate / 1e9);
        int n = 0;
        while (mixed * BLOCK < played + (double) target * BLOCK) {
            blockFrame = mixed * BLOCK;
            if (blockFrame < played) throw new AssertionError("underrun at " + now);
            bus.setBlockLeadMicros(Math.round((heardAt(blockFrame) - now) / 1000.0));
            bus.mix(out, writeFrames);
            mixed += writeFrames / BLOCK;
            n++;
        }
        return n;
    }

    public long mixedFrames() { return mixed * BLOCK; }
}
