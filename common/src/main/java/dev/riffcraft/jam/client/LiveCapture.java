package dev.riffcraft.jam.client;

import dev.riffcraft.api.AudioTap;
import dev.riffcraft.jam.codec.OpusCodec;
import dev.riffcraft.jam.net.LiveAudioPayload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * 本地演奏的采集与上行：
 * <pre>
 * 音频线程 ──onBlock()──▶ PcmRing（SPSC，48 kHz 单声道）──▶ 编码线程 RiffCraft-JamEncode
 *   （只做重采样 + 拷贝，零分配、无锁）                         每 960 样本编码一帧，凑满 2 帧（40 ms）发一个 LiveAudioUp
 * </pre>
 * 只在"已开始演奏流"（{@link #setArmed}）时写环；没在弹时一个包都不发。
 * 发出去的是信号链处理后的单声道信号（不含本地输出音量/音箱方位）：信号链的两路增益都为 0（电吉他没接音箱）时发静音；
 * 本地"输出音量"和游戏音量（主音量 × 唱片机）只影响自己的监听，不影响别人听到的（经 {@link dev.riffcraft.audio.ChainTap} 拿不含这两者的增益）。
 */
public final class LiveCapture implements AudioTap, dev.riffcraft.audio.ChainTap {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    /** 单声道 48 kbps：每帧约 120 B，加包开销约 6.8 KB/s，低于服务器默认 16 KB/s 预算（最低 8 KB/s）。 */
    public static final int BITRATE = 48_000;
    public static final int FRAME = OpusCodec.FRAME;
    private static final int TARGET_RATE = OpusCodec.SAMPLE_RATE;

    private final PcmRing ring;
    private volatile boolean armed;
    /** 测试钩子用：信号链增益为 0（比如电吉他没接音箱）时也照常送信号，而不是送静音。默认 false。 */
    private volatile boolean forceSend;

    // ---- 只在音频线程里用（重采样状态）
    private final float[] scratch = new float[4096];
    private float lastRate;
    private double phase;     // 下一个输出样本在当前块里的输入位置（-1 = 上一块最后一个样本）
    private float prev;

    public LiveCapture(PcmRing ring) { this.ring = ring; }

    public PcmRing ring() { return ring; }

    public boolean armed() { return armed; }

    public void setForceSend(boolean f) { forceSend = f; }

    /** 主线程：开始/结束一个演奏流（开始前必须已经发出 PlayState(true)）。 */
    public void setArmed(boolean a) { armed = a; }

    /** 8 位回绕的流序号。 */
    public static int nextEpoch(int e) { return (e + 1) & 0xFF; }

    @Override
    public void onChainBlock(float[] mono, int frames, float chainGainLeft, float chainGainRight, float sampleRate) {
        onBlock(mono, frames, chainGainLeft, chainGainRight, sampleRate);
    }

    @Override
    public void onBlock(float[] mono, int frames, float gainLeft, float gainRight, float sampleRate) {
        if (!armed || frames <= 0) return;
        boolean silent = !forceSend && !(gainLeft + gainRight > 1e-6f);
        if (sampleRate != lastRate) { lastRate = sampleRate; phase = 0; prev = 0; }
        if (sampleRate == TARGET_RATE || !(sampleRate > 0)) {
            if (!silent) { ring.write(mono, 0, frames); return; }
            for (int off = 0; off < frames; off += scratch.length) {
                int n = Math.min(scratch.length, frames - off);
                Arrays.fill(scratch, 0, n, 0f);
                ring.write(scratch, 0, n);
            }
            return;
        }
        double step = sampleRate / TARGET_RATE;
        int chunk = Math.max(1, (int) ((scratch.length - 2) * step));
        for (int off = 0; off < frames; off += chunk) {
            int n = Math.min(chunk, frames - off);
            int out = 0;
            double p = phase;
            while (p < n - 1) {
                int i = (int) Math.floor(p);
                float a = i < 0 ? prev : mono[off + i];
                float b = mono[off + i + 1];
                scratch[out++] = silent ? 0f : (float) (a + (b - a) * (p - i));
                p += step;
            }
            phase = p - n;
            prev = mono[off + n - 1];
            ring.write(scratch, 0, out);
        }
    }

    // ---------------- 打包（编码线程）

    /** 编码一帧 960 样本到 out，返回字节数（OpusCodec.Encoder::encode 的形状，测试里可替换）。 */
    @FunctionalInterface
    public interface FrameEncoder {
        int encode(float[] pcm, byte[] out);

        /** 编码器延迟（样本）：解码时要丢掉开头这么多个才和输入对齐。默认 0（假编码器）。 */
        default int lookahead() { return 0; }
    }

    /**
     * 把一帧帧 PCM 编码并两帧一包发出。超过 {@value LiveAudioPayload#MAX_FRAME_BYTES} B 的帧跳过并计数（seq 照样前进，
     * 接收方当丢包补偿）；一对里只剩 1 帧就发 1 帧，两帧都超就不发。单线程（编码线程）使用。
     */
    public static final class Packetizer {
        private final FrameEncoder enc;
        private final Consumer<LiveAudioPayload.LiveAudioUp> out;
        private final byte[] buf = new byte[OpusCodec.MAX_PACKET];
        private int seq, epoch;
        private boolean half;
        private byte[] first;
        private int firstSeq;
        private int oversize, encodeErrors;

        public Packetizer(FrameEncoder enc, Consumer<LiveAudioPayload.LiveAudioUp> out) {
            this.enc = enc;
            this.out = out;
        }

        /** 新的演奏流：丢掉没凑满的半个包；seq 继续往下数。 */
        public void startStream(int epoch) {
            this.epoch = epoch & 0xFF;
            if (half) seq = (seq + 1) & 0xFFFF;   // 跳过半个包剩下的位置不影响接收端（新流会重置抖动缓冲）
            half = false;
            first = null;
        }

        public int oversize() { return oversize; }

        public int encodeErrors() { return encodeErrors; }

        public void frame(float[] pcm) {
            byte[] f = null;
            try {
                int n = enc.encode(pcm, buf);
                if (n > LiveAudioPayload.MAX_FRAME_BYTES) oversize++;
                else if (n > 0) f = Arrays.copyOf(buf, n);
            } catch (RuntimeException e) {
                encodeErrors++;
            }
            if (!half) {
                first = f;
                firstSeq = seq;
                half = true;
            } else {
                if (first != null && f != null) out.accept(new LiveAudioPayload.LiveAudioUp(firstSeq, epoch, new byte[][]{first, f}));
                else if (first != null) out.accept(new LiveAudioPayload.LiveAudioUp(firstSeq, epoch, new byte[][]{first}));
                else if (f != null) out.accept(new LiveAudioPayload.LiveAudioUp(seq, epoch, new byte[][]{f}));
                half = false;
                first = null;
            }
            seq = (seq + 1) & 0xFFFF;
        }
    }

    // ---------------- 编码线程

    private volatile int epoch;
    private volatile Thread encoderThread;
    /** 这个流已经交给网络层的包数（日志用）。 */
    private final java.util.concurrent.atomic.AtomicInteger sentPackets = new java.util.concurrent.atomic.AtomicInteger();

    /** 主线程：PlayState(true) 已发出 → 新流（epoch+1）开始采集。 */
    public void streamStarted() {
        epoch = nextEpoch(epoch);
        sentPackets.set(0);
        armed = true;
        LOG.info("Live sharing: sending your playing to the server");
    }

    /** 主线程：停止弹奏（在发 PlayState(false) 之前调），之后不再发包。 */
    public void streamStopped() {
        if (!armed) return;
        armed = false;
        LOG.info("Live sharing: stopped, {} packets sent", sentPackets.get());
    }

    /** 这个流已经发出的包数。 */
    public int sentPackets() { return sentPackets.get(); }

    public boolean encoderRunning() { return encoderThread != null; }

    /** 启动编码线程（幂等）。sender 在编码线程里调用，必须线程安全。 */
    public void startEncoder(Consumer<LiveAudioPayload.LiveAudioUp> sender) {
        startEncoder(() -> OpusCodec.encoder(BITRATE)::encode, sender);
    }

    /** 同上，编码器可替换（测试用）。工厂在编码线程里调用（Concentus 的分配不落在调用者线程）。 */
    public synchronized void startEncoder(java.util.function.Supplier<FrameEncoder> encoderFactory, Consumer<LiveAudioPayload.LiveAudioUp> sender) {
        if (encoderThread != null) return;
        Thread t = new Thread(() -> encodeLoop(encoderFactory, sender), "RiffCraft-JamEncode");
        t.setDaemon(true);
        encoderThread = t;
        t.start();
    }

    public synchronized void stopEncoder() {
        streamStopped();
        Thread t = encoderThread;
        encoderThread = null;
        if (t != null) {
            LockSupport.unpark(t);
            try { t.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private void encodeLoop(java.util.function.Supplier<FrameEncoder> encoderFactory, Consumer<LiveAudioPayload.LiveAudioUp> sender) {
        Thread me = Thread.currentThread();
        FrameEncoder encoder;
        try {
            encoder = encoderFactory.get();
        } catch (Throwable t) {
            LOG.error("Live audio encoder unavailable; your playing will not be sent", t);
            return;
        }
        Packetizer pk = new Packetizer(encoder, p -> {
            try { sender.accept(p); sentPackets.incrementAndGet(); } catch (Throwable t) { LOG.debug("Live audio send failed", t); }
        });
        float[] frame = new float[FRAME];
        int seenEpoch = -1;
        int lastOversize = 0;
        while (encoderThread == me) {
            if (!armed) {
                ring.clear();
                seenEpoch = -1;
                LockSupport.parkNanos(10_000_000L);
                continue;
            }
            int e = epoch;
            if (e != seenEpoch) { seenEpoch = e; pk.startStream(e); }
            while (armed && ring.available() >= FRAME) {
                ring.read(frame, 0, FRAME);
                pk.frame(frame);
            }
            if (pk.oversize() != lastOversize) {
                lastOversize = pk.oversize();
                LOG.debug("Skipped oversize live audio frame ({} total)", lastOversize);
            }
            LockSupport.parkNanos(5_000_000L);
        }
    }
}
