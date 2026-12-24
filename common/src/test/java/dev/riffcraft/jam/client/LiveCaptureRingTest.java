package dev.riffcraft.jam.client;

import com.sun.management.ThreadMXBean;
import dev.riffcraft.jam.net.LiveAudioPayload;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LiveCaptureRingTest {

    @Test void capacityMustBePowerOfTwo() {
        assertThrows(IllegalArgumentException.class, () -> new PcmRing(1000));
        assertEquals(1024, new PcmRing(1024).capacity());
    }

    @Test void preservesOrderAcrossManyWraps() {
        PcmRing r = new PcmRing(64);
        float[] in = new float[37], out = new float[37];
        float next = 0, expect = 0;
        for (int round = 0; round < 1000; round++) {
            for (int i = 0; i < in.length; i++) in[i] = next++;
            assertEquals(37, r.write(in, 0, 37));
            assertEquals(37, r.available());
            assertEquals(37, r.read(out, 0, 37));
            for (int i = 0; i < 37; i++) assertEquals(expect++, out[i], 0f);
            assertEquals(0, r.available());
        }
    }

    @Test void fullRingDropsOverflowAndCountsIt() {
        PcmRing r = new PcmRing(16);
        float[] in = new float[20];
        for (int i = 0; i < 20; i++) in[i] = i;
        assertEquals(16, r.write(in, 0, 20));
        assertEquals(4, r.overflow());
        float[] out = new float[16];
        assertEquals(16, r.read(out, 0, 16));
        for (int i = 0; i < 16; i++) assertEquals(i, out[i], 0f);
        assertEquals(0, r.read(out, 0, 1));
    }

    @Test void partialReadAndSkip() {
        PcmRing r = new PcmRing(16);
        float[] in = {1, 2, 3, 4, 5};
        r.write(in, 0, 5);
        r.skip(2);
        float[] out = new float[8];
        assertEquals(3, r.read(out, 0, 8));
        assertArrayEquals(new float[]{3, 4, 5}, java.util.Arrays.copyOf(out, 3));
        r.write(in, 0, 5);
        r.clear();
        assertEquals(0, r.available());
    }

    @Test void concurrentProducerConsumerKeepsOrder() throws Exception {
        PcmRing r = new PcmRing(256);
        int total = 2_000_000;
        Thread prod = new Thread(() -> {
            float[] b = new float[13];
            int v = 0;
            while (v < total) {
                int n = Math.min(13, total - v);
                for (int i = 0; i < n; i++) b[i] = v + i;
                int w = 0;
                while (w < n) {
                    // 写不下的部分重写（测试用；真实写端会丢弃）
                    int k = r.free() >= n - w ? r.write(b, w, n - w) : 0;
                    w += k;
                    if (k == 0) Thread.onSpinWait();
                }
                v += n;
            }
        });
        prod.start();
        float[] out = new float[29];
        int expect = 0;
        while (expect < total) {
            int n = r.read(out, 0, 29);
            for (int i = 0; i < n; i++) assertEquals((float) expect++, out[i], 0f);
            if (n == 0) Thread.onSpinWait();
        }
        prod.join();
    }

    @Test void tapWritesOnlyWhileArmed() {
        LiveCapture cap = new LiveCapture(new PcmRing(4096));
        float[] block = new float[256];
        java.util.Arrays.fill(block, 0.5f);
        cap.onBlock(block, 256, 1f, 1f, 48000f);
        assertEquals(0, cap.ring().available());
        cap.setArmed(true);
        cap.onBlock(block, 256, 1f, 1f, 48000f);
        assertEquals(256, cap.ring().available());
        float[] out = new float[256];
        cap.ring().read(out, 0, 256);
        assertEquals(0.5f, out[0], 1e-6f);
    }

    @Test void tapSilencesWhenChainIsMuted() {
        LiveCapture cap = new LiveCapture(new PcmRing(4096));
        cap.setArmed(true);
        float[] block = new float[64];
        java.util.Arrays.fill(block, 0.5f);
        cap.onBlock(block, 64, 0f, 0f, 48000f);   // 电吉他没接音箱：本地听不到，别人也听不到
        float[] out = new float[64];
        assertEquals(64, cap.ring().read(out, 0, 64));
        for (float v : out) assertEquals(0f, v, 0f);
    }

    @Test void forceSendIgnoresMutedChainGain() {
        // 测试钩子：主音量 0 → 木吉他链路增益 0，仍要把合成咔哒送出去
        LiveCapture cap = new LiveCapture(new PcmRing(4096));
        cap.setArmed(true);
        cap.setForceSend(true);
        float[] block = new float[64];
        java.util.Arrays.fill(block, 0.5f);
        cap.onBlock(block, 64, 0f, 0f, 48000f);
        float[] out = new float[64];
        assertEquals(64, cap.ring().read(out, 0, 64));
        for (float v : out) assertEquals(0.5f, v, 0f);
    }

    @Test void localOutputVolumeDoesNotChangeWhatOthersHear() {
        // M7：发出去的是"本地音量之前"的信号——本地监听音量调到 0，别人照样听得到
        LiveCapture cap = new LiveCapture(new PcmRing(4096));
        cap.setArmed(true);
        float[] block = new float[64];
        java.util.Arrays.fill(block, 0.5f);
        dev.riffcraft.audio.ChainRunner.deliver(cap, block, 64, 1f, 1f, 0f, 48000f);
        float[] out = new float[64];
        assertEquals(64, cap.ring().read(out, 0, 64));
        for (float v : out) assertEquals(0.5f, v, 1e-6f);
        // 信号链本身静音（没接音箱）仍然发静音
        dev.riffcraft.audio.ChainRunner.deliver(cap, block, 64, 0f, 0f, 1f, 48000f);
        assertEquals(64, cap.ring().read(out, 0, 64));
        for (float v : out) assertEquals(0f, v, 0f);
    }

    @Test void addonTapsStillSeeGainsIncludingOutputVolume() {
        float[] seen = new float[2];
        dev.riffcraft.api.AudioTap t = (mono, frames, gl, gr, sr) -> { seen[0] = gl; seen[1] = gr; };
        dev.riffcraft.audio.ChainRunner.deliver(t, new float[8], 8, 0.8f, 0.4f, 0.5f, 48000f);
        assertEquals(0.4f, seen[0], 1e-6f);
        assertEquals(0.2f, seen[1], 1e-6f);
    }

    @Test void tapResamplesToFortyEightKilohertz() {
        LiveCapture cap = new LiveCapture(new PcmRing(1 << 16));
        cap.setArmed(true);
        float[] block = new float[441];
        for (int i = 0; i < 100; i++) cap.onBlock(block, 441, 1f, 1f, 44100f);   // 1 s @ 44.1k
        int got = cap.ring().available();
        assertTrue(Math.abs(got - 48000) <= 2, "got " + got);
    }

    @Test void writePathAllocatesNothingOver100kWrites() {
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeAllocCounting(mx);
        long tid = Thread.currentThread().getId();
        LiveCapture cap = new LiveCapture(new PcmRing(8192));
        cap.setArmed(true);
        float[] block = new float[128], drain = new float[256];
        for (int i = 0; i < 128; i++) block[i] = (float) Math.sin(i * 0.1);
        Runnable cycle = () -> {
            cap.onBlock(block, 128, 0.7f, 0.9f, 48000f);
            cap.onBlock(block, 128, 0.7f, 0.9f, 44100f);   // 重采样路径
            cap.ring().read(drain, 0, 256);
        };
        for (int i = 0; i < 20_000; i++) cycle.run();   // 预热（JIT）
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 50_000; i++) cycle.run();    // 100k 次写
        long used = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(used <= 1024, "allocated " + used + " bytes");
    }

    // ---------------- 打包（编码线程）

    private static final class Sent {
        final List<LiveAudioPayload.LiveAudioUp> packets = new ArrayList<>();
    }

    /** 假编码器：每帧输出 lens[i] 字节（按调用次数轮转）。 */
    private static LiveCapture.FrameEncoder fakeEncoder(int... lens) {
        int[] k = {0};
        return (pcm, out) -> {
            int n = lens[k[0]++ % lens.length];
            for (int i = 0; i < n; i++) out[i] = (byte) i;
            return n;
        };
    }

    @Test void packetizerSendsTwoFramesPerPacketWithFirstSeq() {
        Sent s = new Sent();
        LiveCapture.Packetizer p = new LiveCapture.Packetizer(fakeEncoder(200), s.packets::add);
        p.startStream(7);
        float[] f = new float[960];
        for (int i = 0; i < 6; i++) p.frame(f);
        assertEquals(3, s.packets.size());
        assertEquals(0, s.packets.get(0).seq());
        assertEquals(2, s.packets.get(1).seq());
        assertEquals(4, s.packets.get(2).seq());
        for (var u : s.packets) { assertEquals(2, u.frameCount()); assertEquals(7, u.streamEpoch()); }
    }

    @Test void oversizeFrameIsSkippedAndCounted() {
        Sent s = new Sent();
        // 第 1 帧 500 B（超过 400）：跳过；第 2 帧正常 → 包里只有 1 帧，seq 指向它
        LiveCapture.Packetizer p = new LiveCapture.Packetizer(fakeEncoder(500, 200, 200, 450), s.packets::add);
        p.startStream(1);
        float[] f = new float[960];
        for (int i = 0; i < 4; i++) p.frame(f);
        assertEquals(2, p.oversize());
        assertEquals(2, s.packets.size());
        assertEquals(1, s.packets.get(0).seq());
        assertEquals(1, s.packets.get(0).frameCount());
        assertEquals(2, s.packets.get(1).seq());
        assertEquals(1, s.packets.get(1).frameCount());
    }

    @Test void bothFramesOversizeSendsNothing() {
        Sent s = new Sent();
        LiveCapture.Packetizer p = new LiveCapture.Packetizer(fakeEncoder(401), s.packets::add);
        p.startStream(1);
        float[] f = new float[960];
        p.frame(f); p.frame(f);
        assertTrue(s.packets.isEmpty());
        assertEquals(2, p.oversize());
    }

    @Test void newStreamDropsHalfPacketAndSeqContinues() {
        Sent s = new Sent();
        LiveCapture.Packetizer p = new LiveCapture.Packetizer(fakeEncoder(100), s.packets::add);
        float[] f = new float[960];
        p.startStream(1);
        p.frame(f); p.frame(f); p.frame(f);   // 第 3 帧在半个包里
        p.startStream(2);
        p.frame(f); p.frame(f);
        assertEquals(2, s.packets.size());
        assertEquals(2, s.packets.get(1).streamEpoch());
        assertEquals(2, s.packets.get(1).frameCount());
        assertNotEquals(s.packets.get(0).seq(), s.packets.get(1).seq());
    }

    @Test void epochWrapsAtEightBits() {
        assertEquals(0, LiveCapture.nextEpoch(255));
        assertEquals(1, LiveCapture.nextEpoch(0));
    }

    @Test void encoderThreadHonoursArmAndEpochHandshake() throws Exception {
        LiveCapture cap = new LiveCapture(new PcmRing(1 << 14));
        var sent = new java.util.concurrent.CopyOnWriteArrayList<LiveAudioPayload.LiveAudioUp>();
        cap.startEncoder(() -> fakeEncoder(100), sent::add);
        try {
            float[] block = new float[960];
            // 没开始流：写不进环，也不发
            cap.onBlock(block, 960, 1f, 1f, 48000f);
            cap.onBlock(block, 960, 1f, 1f, 48000f);
            Thread.sleep(60);
            assertTrue(sent.isEmpty(), "nothing sent before streamStarted");

            cap.streamStarted();
            cap.onBlock(block, 960, 1f, 1f, 48000f);
            cap.onBlock(block, 960, 1f, 1f, 48000f);
            waitFor(() -> sent.size() >= 1);
            int e1 = sent.get(0).streamEpoch();

            cap.streamStopped();
            int n = sent.size();
            for (int i = 0; i < 4; i++) cap.onBlock(block, 960, 1f, 1f, 48000f);
            Thread.sleep(60);
            assertEquals(n, sent.size(), "no packets after disarm");
            assertEquals(n, cap.sentPackets(), "the logged count matches what was sent");

            cap.streamStarted();
            cap.onBlock(block, 960, 1f, 1f, 48000f);
            cap.onBlock(block, 960, 1f, 1f, 48000f);
            waitFor(() -> sent.size() > n);
            assertEquals(LiveCapture.nextEpoch(e1), sent.get(sent.size() - 1).streamEpoch(), "epoch bumped on re-arm");
        } finally {
            cap.stopEncoder();
        }
    }

    private static void waitFor(java.util.function.BooleanSupplier c) throws InterruptedException {
        long end = System.nanoTime() + 2_000_000_000L;
        while (!c.getAsBoolean()) {
            assertTrue(System.nanoTime() < end, "timed out");
            Thread.sleep(5);
        }
    }

    static void assumeAllocCounting(ThreadMXBean mx) {
        org.junit.jupiter.api.Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
    }
}
