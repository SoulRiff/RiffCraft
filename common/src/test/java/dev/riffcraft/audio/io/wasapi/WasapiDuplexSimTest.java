package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 假时钟模拟：采集端每 10 ms 来一个 480 帧的包（48 kHz 正弦），渲染端按 periodFrames 取，时钟偏 ±0.01%。
 * 模拟 10 分钟：积压不增长、不越界，输出没有硬切（正弦相邻样本差不超过阈值），循环体零分配。
 */
class WasapiDuplexSimTest {
    private static final int RATE = 48000, PACKET = 480;
    private static final double FREQ = 440, AMP = 0.5;

    /** 采集：按模拟时间"到达"的包，交错 float32 立体声，声道 0 是正弦、声道 1 是噪声样的反相。 */
    static final class SimCapture implements WasapiApi.Capture {
        final WasapiFormat.Format fmt = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, RATE, 2);
        final byte[] pkt = new byte[PACKET * 8];
        final ByteBuffer bb = ByteBuffer.wrap(pkt).order(ByteOrder.LITTLE_ENDIAN);
        long arrived, delivered, sample;
        boolean inBuffer;

        @Override public int getNextPacketSize() { return S_OK; }
        @Override public int nextPacketFrames() { return delivered < arrived ? PACKET : 0; }
        @Override public int getBuffer() {
            if (delivered >= arrived) return AUDCLNT_S_BUFFER_EMPTY;
            for (int i = 0; i < PACKET; i++) {
                float v = (float) (AMP * Math.sin(2 * Math.PI * FREQ * (sample + i) / RATE));
                bb.putFloat(i * 8, v);
                bb.putFloat(i * 8 + 4, -v);
            }
            inBuffer = true;
            return S_OK;
        }
        @Override public int frames() { return PACKET; }
        @Override public int flags() { return 0; }
        @Override public void copy(byte[] dst, int bytes) { System.arraycopy(pkt, 0, dst, 0, bytes); }
        @Override public int releaseBuffer(int frames) {
            if (!inBuffer) return 0x88890009; // AUDCLNT_E_OUT_OF_ORDER
            inBuffer = false;
            delivered++;
            sample += frames;
            return S_OK;
        }
        @Override public boolean isDirect() { return true; }
        @Override public void release() {}
    }

    /** 渲染：收下写入的数据，逐样本检查声道 0 的跳变。 */
    static final class SimRender implements WasapiApi.Render {
        final byte[] buf;
        final ByteBuffer bb;
        int requested;
        float prev;
        float maxJump;
        long frames;
        long checkFrom;

        SimRender(int maxFrames) {
            buf = new byte[maxFrames * 4 * 2];
            bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        }

        @Override public int getBuffer(int n) { requested = n; return S_OK; }
        @Override public void write(byte[] src, int bytes) { System.arraycopy(src, 0, buf, 0, bytes); }
        @Override public int releaseBuffer(int n, int flags) {
            if (n != requested) return 0x88890006; // AUDCLNT_E_INVALID_SIZE
            for (int i = 0; i < n; i++) {
                float v = bb.getFloat(i * 8);
                if (frames >= checkFrom) {
                    float d = Math.abs(v - prev);
                    if (d > maxJump) maxJump = d;
                }
                prev = v;
                frames++;
            }
            return S_OK;
        }
        @Override public boolean isDirect() { return true; }
        @Override public void release() {}
    }

    /** 渲染端 IAudioClient：共享模式下稳态的 padding（= 缓冲 − 一个周期）。 */
    static final class SimClient implements WasapiApi.Client {
        final int padding;
        SimClient(int padding) { this.padding = padding; }
        @Override public int currentPadding() { return S_OK; }
        @Override public int paddingFrames() { return padding; }
        // 冷路径方法在模拟里用不到
        @Override public boolean hasClient3() { return false; }
        @Override public int isFormatSupportedExclusive(byte[] f) { throw new UnsupportedOperationException(); }
        @Override public ComResult<MixFormat> mixFormat() { throw new UnsupportedOperationException(); }
        @Override public ComResult<AudioClient.DevicePeriod> devicePeriod() { throw new UnsupportedOperationException(); }
        @Override public ComResult<AudioClient.EnginePeriod> sharedModeEnginePeriod(byte[] f) { throw new UnsupportedOperationException(); }
        @Override public int initialize(int a, int b, long c, long d, byte[] f) { throw new UnsupportedOperationException(); }
        @Override public int initializeSharedAudioStream(int a, int b, byte[] f) { throw new UnsupportedOperationException(); }
        @Override public ComResult<Integer> bufferSize() { throw new UnsupportedOperationException(); }
        @Override public ComResult<Long> streamLatency() { throw new UnsupportedOperationException(); }
        @Override public int setEventHandle(long h) { throw new UnsupportedOperationException(); }
        @Override public int start() { throw new UnsupportedOperationException(); }
        @Override public int stop() { throw new UnsupportedOperationException(); }
        @Override public int reset() { throw new UnsupportedOperationException(); }
        @Override public ComResult<WasapiApi.Capture> captureClient(int m) { throw new UnsupportedOperationException(); }
        @Override public ComResult<WasapiApi.Render> renderClient(int m) { throw new UnsupportedOperationException(); }
        @Override public boolean isDirect() { return true; }
        @Override public void release() {}
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    @ParameterizedTest(name = "exclusive={0} period={1} drift={2}")
    @CsvSource({"true, 144, 0.0001", "true, 144, -0.0001", "false, 128, 0.0001", "false, 480, -0.0001"})
    void tenMinutesOfDriftNeitherGrowsNorCuts(boolean exclusive, int period, double drift) {
        SimCapture cap = new SimCapture();
        int renBuffer = exclusive ? period : 2 * period;
        SimRender ren = new SimRender(renBuffer);
        SimClient client = new SimClient(exclusive ? 0 : renBuffer - period);
        WasapiFormat.Format renFmt = WasapiFormat.of(WasapiFormat.Kind.FLOAT32, RATE, 2);
        WasapiDuplex d = new WasapiDuplex(cap, ren, client, cap.fmt, renFmt, 0, exclusive,
                PACKET, PACKET * 2, period, renBuffer);
        d.processor((buf, n, g) -> { g[0] = 1f; g[1] = 1f; });

        // 渲染时钟：每个周期 = period / (RATE·(1+drift)) 秒；采集时钟：每 10 ms 一个包（名义时钟）
        double renderDt = period / (RATE * (1 + drift));
        long wakes = (long) (600.0 / renderDt);
        long warm = (long) (2.0 / renderDt);
        ren.checkFrom = RATE;   // 第一秒（启动淡入）之后开始检查跳变
        int maxBacklog = 0;
        long sumFirst = 0, sumLast = 0, nFirst = 0, nLast = 0;
        long minuteWakes = (long) (60.0 / renderDt);
        long allocBefore = 0, allocAfter = 0;
        long measureFrom = warm, measureTo = warm + 20000;
        int underrunsAfterWarm = -1;
        for (long k = 0; k < wakes; k++) {
            double t = (k + 1) * renderDt;
            cap.arrived = (long) (t / 0.010);
            if (k == measureFrom) allocBefore = allocated();
            int hr = d.pump();
            if (k == measureTo) allocAfter = allocated();
            if (hr != S_OK) fail("pump failed at wake " + k + ": " + WasapiIds.name(hr));   // 不在热路径里拼字符串
            if (k == warm) underrunsAfterWarm = d.underruns();
            if (k > warm) {
                int b = d.backlog();
                if (b > maxBacklog) maxBacklog = b;
                if (k < warm + minuteWakes) { sumFirst += b; nFirst++; }
                if (k >= wakes - minuteWakes) { sumLast += b; nLast++; }
            }
        }
        int io = Math.max(PACKET, period);
        assertTrue(maxBacklog <= 2 * io + period, "backlog " + maxBacklog);
        double meanFirst = (double) sumFirst / nFirst, meanLast = (double) sumLast / nLast;
        assertTrue(Math.abs(meanLast - meanFirst) < 160, "backlog drifted: first-minute mean " + meanFirst + " last-minute mean " + meanLast);
        double natural = AMP * 2 * Math.PI * FREQ / RATE;   // 正弦相邻样本的最大差
        assertTrue(ren.maxJump < 3 * natural, "hard cut: max jump " + ren.maxJump + " (natural " + natural + ")");
        assertEquals(underrunsAfterWarm, d.underruns(), "no underruns after warm-up");
        assertEquals(0, d.glitches());
        assertTrue(ren.frames > 599L * RATE, "rendered " + ren.frames);
        assertTrue(allocAfter - allocBefore <= 1024, "loop body allocated " + (allocAfter - allocBefore) + " bytes over 20000 wakes");
    }
}
