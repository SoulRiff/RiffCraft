package dev.riffcraft.test;

import dev.riffcraft.audio.io.AudioBackend;
import dev.riffcraft.audio.io.LatencyEstimate;

import java.util.concurrent.locks.LockSupport;

/**
 * 测试钩子专用的"声卡"：不碰任何真实设备（没有输入设备也能跑）。readBlock 按实时节拍（blockFrames / 48 kHz）阻塞，
 * 交出 {@link ClickGenerator} 生成的静音 + 咔哒；writeBlock 丢掉本地监听（发送端不出声）。
 * 每个咔哒在交给信号链的那一刻（readBlock 返回前）往 {@link #tx} 环里记一条 (序号, 微秒时间戳)，只做原始类型写入。
 */
public final class SyntheticClickBackend implements AudioBackend {
    public static final float RATE = 48000f;
    /** (seq, epochMicros)；日志线程消费。 */
    private final EventRing tx;
    private final TestConfig cfg;
    private ClickGenerator gen;
    private float[] tmp = new float[0];
    private long blockNanos, deadline;
    private int frames;
    /** 跨后端实例连续编号（引擎重开时不从 0 重来）；同一时刻只有一个音频线程。 */
    private static long seq;

    public SyntheticClickBackend(TestConfig cfg, EventRing tx) {
        this.cfg = cfg;
        this.tx = tx;
    }

    @Override
    public void open(String inputDevice, String outputDevice, int blockFrames) {
        frames = blockFrames;
        tmp = new float[blockFrames];
        blockNanos = Math.round(blockFrames * 1e9 / RATE);
        gen = new ClickGenerator(RATE, cfg.clickHz(), cfg.clickMs(), cfg.clickFreq(), cfg.clickDbfs());
        deadline = System.nanoTime();
    }

    @Override
    public boolean readBlock(int channel, float gain, float[] out) {
        deadline += blockNanos;
        long now;
        while ((now = System.nanoTime()) < deadline) {
            if (Thread.currentThread().isInterrupted()) return false;
            LockSupport.parkNanos(deadline - now);
        }
        if (now - deadline > 5 * blockNanos) deadline = now;   // 被卡住（GC 等）：不连发追赶，从现在重新计时
        int n = Math.min(out.length, frames);
        long first = gen.clicks();
        int start = gen.fill(tmp, n);
        for (int i = 0; i < n; i++) out[i] = tmp[i] * gain;
        if (start >= 0) {
            long t = TestClock.toEpochMicros(System.nanoTime()) + Math.round(start * 1e6 / RATE);
            tx.put(seq++, t, first, 0, 0, 0);
        }
        return true;
    }

    @Override
    public void writeBlock(float[] mono, float gainL, float gainR) { /* 发送端本地不出声 */ }

    @Override
    public LatencyEstimate latency() {
        return new LatencyEstimate(0, LatencyEstimate.framesToMs(frames, RATE), 0, 0);
    }

    @Override
    public String name() { return "Synthetic (test)"; }

    @Override
    public String openedInput() { return "synthetic-click"; }

    @Override
    public String warning() { return ""; }

    @Override
    public void close() {}
}
