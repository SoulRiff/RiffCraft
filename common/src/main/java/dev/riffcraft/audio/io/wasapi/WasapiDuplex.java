package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.FloatRing;
import dev.riffcraft.audio.io.PcmCodec;
import dev.riffcraft.audio.io.RealtimeProcessor;
import dev.riffcraft.audio.io.RingRender;

import java.nio.ByteBuffer;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;

/**
 * WASAPI 音频循环体：每次渲染事件调用一次 {@link #pump()}。只在音频线程上用；零分配、不加锁、不打日志
 * （计数器是 volatile int，别的线程读）。
 *
 * <ol>
 *   <li>把采集端所有包读进 {@link FloatRing}（{@link WasapiFormat#toFloat} 取所选声道；SILENT 包写 0）；</li>
 *   <li>可写帧数：独占 = 缓冲帧数；共享 = 缓冲 − padding；</li>
 *   <li>{@link RingRender} 取那么多帧（硬裁剪 + 取数闸门 + 漂移纠正 + 去爆音），交给 {@link RealtimeProcessor}；</li>
 *   <li>软限幅后 {@link WasapiFormat#fromFloat} 转成设备格式，GetBuffer → 拷贝 → ReleaseBuffer。</li>
 * </ol>
 * 返回 S_OK 或第一个失败的 HRESULT（调用者据此判断断开 / 出错）。
 */
final class WasapiDuplex {
    /** 一次唤醒最多读多少个采集包（防止驱动异常时死循环）。 */
    static final int MAX_PACKETS_PER_WAKE = 64;

    private final WasapiApi.Capture cap;
    private final WasapiApi.Render ren;
    private final WasapiApi.Client renClient;
    private final WasapiFormat.Format capFmt, renFmt;
    private final int channel;
    private final boolean exclusive;
    private final int capBufferFrames, renBufferFrames;
    private final int renPeriodFrames;
    private int inIo;

    private final FloatRing ring;
    private final RingRender render;
    private final byte[] capBytes, renBytes;
    private final ByteBuffer capBB, renBB;
    private final float[] capTmp, mono;
    private final float[] gains = new float[2];
    private volatile RealtimeProcessor processor;

    private boolean seenPacket;
    private volatile int glitches, underruns, drops, emptyWakes, overflows;
    private volatile float outPeak;

    WasapiDuplex(WasapiApi.Capture cap, WasapiApi.Render ren, WasapiApi.Client renClient,
                 WasapiFormat.Format capFmt, WasapiFormat.Format renFmt, int channel, boolean exclusive,
                 int capPeriodFrames, int capBufferFrames, int renPeriodFrames, int renBufferFrames) {
        this.cap = cap;
        this.ren = ren;
        this.renClient = renClient;
        this.capFmt = capFmt;
        this.renFmt = renFmt;
        this.channel = Math.max(0, Math.min(channel, capFmt.channels() - 1));
        this.exclusive = exclusive;
        this.capBufferFrames = Math.max(1, capBufferFrames);
        this.renBufferFrames = Math.max(1, renBufferFrames);
        this.renPeriodFrames = Math.max(1, renPeriodFrames);
        this.inIo = Math.max(1, capPeriodFrames);
        int maxIo = Math.max(this.capBufferFrames, this.renBufferFrames);
        ring = new FloatRing(Math.max(8192, 8 * maxIo));
        render = new RingRender(capFmt.rate(), this.renBufferFrames);
        capBytes = new byte[this.capBufferFrames * capFmt.frameBytes()];
        renBytes = new byte[this.renBufferFrames * renFmt.frameBytes()];
        capBB = ByteBuffer.wrap(capBytes);
        renBB = ByteBuffer.wrap(renBytes);
        capTmp = new float[this.capBufferFrames];
        mono = new float[this.renBufferFrames];
    }

    void processor(RealtimeProcessor p) { processor = p; }

    /** 一次唤醒的全部工作。 */
    int pump() {
        int hr = drainCapture();
        if (hr < 0) return hr;
        int n;
        if (exclusive) n = renBufferFrames;
        else {
            hr = renClient.currentPadding();
            if (hr < 0) return hr;
            n = renBufferFrames - renClient.paddingFrames();
        }
        if (n <= 0) return S_OK;
        if (n > renBufferFrames) n = renBufferFrames;
        render.render(ring, mono, n, inIo, renPeriodFrames);
        underruns = render.underruns();
        drops = render.drops();
        RealtimeProcessor p = processor;
        float gl = 0f, gr = 0f;
        if (p != null) {
            gains[0] = gains[1] = 1f;   // 处理器没设置增益时按 1
            p.process(mono, n, gains);
            gl = gains[0];
            gr = gains[1];
        }   // 没有处理器（启动/停止的瞬间）：输出静音，不能把未处理的原始信号放出去
        // 软限幅（同 CoreAudio）：先按较大的增益限幅，另一声道按比例缩小
        float g = Math.max(Math.abs(gl), Math.abs(gr));
        float pk = outPeak;
        if (g > 0f) {
            for (int i = 0; i < n; i++) {
                float v = PcmCodec.softLimit(mono[i] * g);
                mono[i] = v;
                float a = Math.abs(v);
                if (a > pk) pk = a;
            }
            gl /= g;
            gr /= g;
        }
        outPeak = pk;
        hr = ren.getBuffer(n);
        if (hr < 0) return hr;
        WasapiFormat.fromFloat(mono, gl, gr, renBB, 0, renFmt, n);
        ren.write(renBytes, n * renFmt.frameBytes());
        hr = ren.releaseBuffer(n, 0);
        return hr < 0 ? hr : S_OK;
    }

    private int drainCapture() {
        boolean got = false;
        for (int k = 0; k < MAX_PACKETS_PER_WAKE; k++) {
            int hr = cap.getNextPacketSize();
            if (hr < 0) return hr;
            if (cap.nextPacketFrames() == 0) break;
            hr = cap.getBuffer();
            if (hr < 0) return hr;
            if (hr == AUDCLNT_S_BUFFER_EMPTY) break;
            int f = cap.frames();
            int flags = cap.flags();
            int use = Math.min(f, capBufferFrames);
            if (use < f) glitches++;   // 驱动给的包比缓冲还大：只用前面一段
            if ((flags & AUDCLNT_BUFFERFLAGS_SILENT) != 0) {
                for (int i = 0; i < use; i++) capTmp[i] = 0f;
            } else {
                cap.copy(capBytes, use * capFmt.frameBytes());
                WasapiFormat.toFloat(capBB, 0, capFmt, channel, capTmp, use);
            }
            if ((flags & AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY) != 0 && seenPacket) glitches++;   // 开始后第一包的不连续标志是正常的
            seenPacket = true;
            int w = ring.write(capTmp, use);
            if (w < use) overflows++;
            if (use > inIo) inIo = use;
            hr = cap.releaseBuffer(f);
            if (hr < 0) return hr;
            got = true;
        }
        emptyWakes = got ? 0 : emptyWakes + 1;
        return S_OK;
    }

    /** 恢复播放前（音频线程上）：丢掉环形缓冲里的旧数据。 */
    void clearBacklog() {
        ring.clear();
        seenPacket = false;
        emptyWakes = 0;
    }

    int backlog() { return ring.available(); }
    int glitches() { return glitches + overflows; }
    int underruns() { return underruns; }
    int drops() { return drops; }
    int driftDrops() { return render.driftDrops(); }
    int driftDups() { return render.driftDups(); }
    int emptyWakes() { return emptyWakes; }
    int inIo() { return inIo; }

    /** 读并清零输出峰值（监视线程用；竞争最多丢一个峰值，无所谓）。 */
    float takeOutPeak() {
        float p = outPeak;
        outPeak = 0f;
        return p;
    }
}
