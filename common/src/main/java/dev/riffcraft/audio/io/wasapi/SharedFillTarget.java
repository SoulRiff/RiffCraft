package dev.riffcraft.audio.io.wasapi;

import java.util.function.LongSupplier;

/**
 * 共享模式渲染的"补到多少"水位（帧），{@link WasapiDuplex} 和远程混音输出（{@link WasapiRemoteStream}）共用。
 * 纯逻辑、单线程（渲染线程）、零分配、不加锁。
 *
 * <ul>
 *   <li>起点 = 一个周期 + {@link #margin}（1.5 ms，至少 16 帧），不超过缓冲：引擎每个周期取走一个周期，唤醒时 padding ≈ 余量；</li>
 *   <li>饿了（唤醒时 padding = 0，引擎把我们写的全取走了）：水位抬高一个余量，最多到缓冲；</li>
 *   <li>连续 {@link #DECAY_NS}（60 s）没饿过：降回一个余量，不低于下限；</li>
 *   <li>下限锁：衰减后 60 s 内又饿 = 衰减前那一档是必需的，锁成下限（否则每分钟 衰减→饿→抬高 地循环）。只在新建时复位。</li>
 * </ul>
 * 每次唤醒只写 min(缓冲 − padding, 水位 − padding) 帧，不是整个空闲（那会让排队一直是整个缓冲）。
 */
public final class SharedFillTarget {
    /** 水位余量（秒）。 */
    public static final double MARGIN_S = 0.0015;
    /** 衰减间隔：这么久没饿过，水位降一个余量。 */
    public static final long DECAY_NS = 60_000_000_000L;

    private final int buffer, margin, initial;
    private int target, floor, starves;
    private LongSupplier clock;
    private long lastStarveNs;
    /** 上次衰减的时刻（0 = 从没衰减过）。 */
    private long lastDecayNs;

    /** @param clock 纳秒时钟；用方法引用（{@code System::nanoTime}）只创建一次，热路径不分配 */
    public SharedFillTarget(int period, int buffer, int rate, LongSupplier clock) {
        this.buffer = Math.max(1, buffer);
        this.margin = margin(rate);
        this.initial = initial(period, buffer, rate);
        this.target = initial;
        this.floor = initial;
        this.clock = clock;
        this.lastStarveNs = clock.getAsLong();
    }

    /** 余量：1.5 ms（48 kHz 时 72 帧），至少 16 帧。 */
    public static int margin(int rate) { return Math.max(16, (int) Math.round(rate * MARGIN_S)); }

    /** 起始水位：一个周期 + 余量，不超过缓冲。 */
    public static int initial(int period, int buffer, int rate) {
        int b = Math.max(1, buffer);
        return Math.min(b, Math.max(1, period) + margin(rate));
    }

    /**
     * 渲染唤醒时调：按当前 padding 更新水位（饿了抬高 / 久没饿衰减），返回这次要写的帧数（可能 ≤ 0 = 不用写）。
     * 零分配。
     */
    public int framesToWrite(int padding) {
        if (padding <= 0) {
            starves++;
            long now = clock.getAsLong();
            if (target < buffer) target = Math.min(buffer, target + margin);
            if (lastDecayNs != 0 && now - lastDecayNs < DECAY_NS) floor = Math.max(floor, target);
            lastStarveNs = now;
        } else if (target > floor) {
            long now = clock.getAsLong();
            if (now - lastStarveNs >= DECAY_NS) {
                target = Math.max(floor, target - margin);
                lastStarveNs = now;
                lastDecayNs = now;
            }
        }
        return Math.min(buffer - padding, target - padding);
    }

    public int target() { return target; }

    public int floor() { return floor; }

    public int initial() { return initial; }

    public int margin() { return margin; }

    public int buffer() { return buffer; }

    /** 唤醒时 padding 已经是 0 的次数。 */
    public int starves() { return starves; }

    /** 水位已经顶到缓冲（再饿也抬不高了）。 */
    public boolean atCap() { return target >= buffer; }

    /** 测试用：换时钟（重新从"现在"开始计衰减）。 */
    void clockForTest(LongSupplier c) {
        clock = c;
        lastStarveNs = c.getAsLong();
    }
}
