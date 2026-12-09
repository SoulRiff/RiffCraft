package dev.riffcraft.jam.client;

import dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioDown;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RemoteVoicesTest {
    private static final long MS = 1_000_000L;

    private final Map<Integer, UUID> players = new HashMap<>();
    private final Map<Integer, Vec3> positions = new HashMap<>();
    private final Set<UUID> muted = new HashSet<>();
    private final RemoteMix.Bus bus = new RemoteMix.Bus(256);
    private final RemoteVoices voices = new RemoteVoices(players::get, () -> muted, bus);

    private UUID player(int id) {
        UUID u = new UUID(0, id);
        players.put(id, u);
        return u;
    }

    private static LiveAudioDown pkt(int id, int seq, int epoch) {
        return new LiveAudioDown(id, seq & 0xFFFF, epoch, new byte[][]{{1, 2, 3}, {4, 5, 6}});
    }

    /** 按 40 ms 一个包送 n 个包，每 20 ms 跑一次解码线程。返回结束时间。 */
    private long stream(int id, int epoch, int seq0, int n, long t) {
        for (int i = 0; i < n; i++) {
            assertTrue(voices.offer(pkt(id, seq0 + 2 * i, epoch), t));
            voices.decodeTick(t);
            voices.updatePositions(positions::get, Vec3.ZERO);   // 没有位置的路保持不可听
            voices.decodeTick(t + 20 * MS);
            t += 40 * MS;
        }
        return t;
    }

    @Test void createsVoiceOnFirstPacketAndAddsToMix() {
        player(5);
        voices.offer(pkt(5, 0, 1), 0);
        voices.decodeTick(0);
        assertNotNull(voices.voice(5));
        assertEquals(1, bus.sources().length);
        assertSame(voices.voice(5), bus.sources()[0]);
    }

    @Test void voiceReleasedOneSecondAfterLastPacket() {
        player(5);
        long t = stream(5, 1, 0, 5, 0);
        long last = t - 40 * MS;
        voices.decodeTick(last + 999 * MS);
        assertNotNull(voices.voice(5), "still held just under 1 s");
        voices.decodeTick(last + 1001 * MS);
        assertNull(voices.voice(5));
        assertEquals(0, bus.sources().length);
    }

    @Test void epochChangeResetsVoice() {
        player(5);
        long t = stream(5, 1, 0, 5, 0);
        RemoteVoices.Voice v1 = voices.voice(5);
        assertEquals(1, v1.epoch());
        stream(5, 2, 1000, 1, t);
        RemoteVoices.Voice v2 = voices.voice(5);
        assertNotSame(v1, v2);
        assertEquals(2, v2.epoch());
        assertEquals(1, bus.sources().length, "old voice removed from mix");
        assertSame(v2, bus.sources()[0]);
        assertEquals(1, voices.resets());
    }

    @Test void decodedAudioReachesTheVoiceRing() {
        player(5);
        positions.put(5, new Vec3(1, 0, 0));
        stream(5, 1, 0, 10, 0);
        // 抖动缓冲 60 ms 后开始出帧（坏包 → PLC，也是 960 样本/帧）
        assertTrue(voices.voice(5).buffered() >= 960, "buffered " + voices.voice(5).buffered());
    }

    @Test void nonPlayerEntityIdsAreDropped() {
        assertFalse(voices.offer(pkt(99, 0, 1), 0));   // 99 不是玩家
        voices.decodeTick(0);
        assertNull(voices.voice(99));
        assertEquals(1, voices.droppedNonPlayer());
        assertEquals(0, bus.sources().length);
    }

    @Test void mutedPlayersAreDropped() {
        UUID u = player(5);
        muted.add(u);
        assertFalse(voices.offer(pkt(5, 0, 1), 0));
        voices.decodeTick(0);
        assertNull(voices.voice(5));
        assertEquals(1, voices.droppedMuted());
    }

    @Test void mutingMidStreamSilencesImmediately() {
        UUID u = player(5);
        stream(5, 1, 0, 5, 0);
        positions.put(5, new Vec3(1, 0, 0));
        voices.updatePositions(positions::get, Vec3.ZERO);
        assertTrue(voices.voice(5).audible());
        muted.add(u);
        voices.updatePositions(positions::get, Vec3.ZERO);
        assertFalse(voices.voice(5).audible());
    }

    @Test void onlyEightNearestAreMixed() {
        for (int id = 1; id <= 10; id++) {
            player(id);
            voices.offer(pkt(id, 0, 1), 0);
            positions.put(id, new Vec3(id * 2, 0, 0));   // id 越大越远
        }
        voices.decodeTick(0);
        voices.updatePositions(positions::get, Vec3.ZERO);
        for (int id = 1; id <= 8; id++) assertTrue(voices.voice(id).audible(), "voice " + id);
        assertFalse(voices.voice(9).audible());
        assertFalse(voices.voice(10).audible());
        // 远处的走近：重新选
        positions.put(10, new Vec3(0.5, 0, 0));
        voices.updatePositions(positions::get, Vec3.ZERO);
        assertTrue(voices.voice(10).audible());
        assertFalse(voices.voice(8).audible());
        assertEquals(new Vec3(0.5, 0, 0), voices.voice(10).position());
    }

    @Test void inaudibleVoiceDiscardsInsteadOfQueueing() {
        player(5);
        positions.put(5, new Vec3(1, 0, 0));
        stream(5, 1, 0, 10, 0);
        RemoteVoices.Voice v = voices.voice(5);
        int before = v.buffered();
        assertTrue(before > 0);
        positions.remove(5);
        voices.updatePositions(positions::get, Vec3.ZERO);
        float[] block = new float[256];
        assertFalse(v.read(block, 256), "no position → inaudible");
        assertEquals(0, v.buffered(), "inaudible read drops what was buffered");
    }

    @Test void noOldAudioAfterBecomingAudible() {
        RemoteVoices.Voice v = bare();
        fill(v, 3000, 0.9f);            // 不可听期间攒下的"旧"声音
        float[] block = new float[480];
        assertFalse(v.read(block, 480));
        assertEquals(0, v.buffered());
        fill(v, 2000, 0.1f);            // 新声音
        v.audible = true;
        for (int r = 0; r < 3; r++) {
            assertTrue(v.read(block, 480));
            for (float x : block) assertTrue(Math.abs(x) <= 0.1f + 1e-6f, "old audio leaked: " + x);
        }
    }

    // ---------------- Voice.read：起播、漂移纠正、最后手段的裁剪、欠载

    private static final UUID U = new UUID(0, 77);

    private static RemoteVoices.Voice bare() { return new RemoteVoices.Voice(77, U, 1, 0); }

    private static void fill(RemoteVoices.Voice v, int n, float value) {
        float[] b = new float[n];
        java.util.Arrays.fill(b, value);
        assertEquals(n, v.ring.write(b, 0, n));
    }

    /** 连续相位的正弦写进环（440 Hz，幅度 0.5）。 */
    private static int sine(RemoteVoices.Voice v, int n, int phase) {
        float[] b = new float[n];
        for (int i = 0; i < n; i++) b[i] = (float) (0.5 * Math.sin(2 * Math.PI * 440 * (phase + i) / 48000.0));
        assertEquals(n, v.ring.write(b, 0, n));
        return phase + n;
    }

    private static float maxJump(float[] all, int n) {
        float m = 0;
        for (int i = 1; i < n; i++) m = Math.max(m, Math.abs(all[i] - all[i - 1]));
        return m;
    }

    @Test void primingWaitsForTwoFramesThenFadesIn() {
        RemoteVoices.Voice v = bare();
        v.audible = true;
        float[] block = new float[480];
        fill(v, RemoteVoices.PRIME - 1, 0.5f);
        assertFalse(v.read(block, 480), "not primed yet");
        assertEquals(RemoteVoices.PRIME - 1, v.buffered(), "waiting does not consume");
        fill(v, 1, 0.5f);
        assertTrue(v.read(block, 480));
        assertEquals(0f, block[0], 1e-6f);                          // 淡入从 0 开始
        assertTrue(block[RemoteVoices.FADE / 2] < 0.5f);
        assertEquals(0.5f, block[RemoteVoices.FADE + 10], 1e-6f);    // 淡入后原样
    }

    private static float sv(int i) { return (float) (0.5 * Math.sin(2 * Math.PI * 440 * i / 48000.0)); }

    @Test void driftAboveHighWaterDropsOneSamplePerBlock() {
        RemoteVoices.Voice v = bare();
        v.audible = true;
        sine(v, RemoteVoices.HIGH_WATER + 200, 0);
        float[] block = new float[480];
        assertTrue(v.read(block, 480));
        assertEquals(RemoteVoices.HIGH_WATER + 200 - 481, v.buffered());
        assertEquals(1, v.squeezes);
        assertEquals(0, v.trims);
        int k = 240;
        // 中间两个样本合成它们的平均（插值，不是直接跳过一个）
        for (int i = RemoteVoices.FADE; i < 480; i++) {
            float want = i < k ? sv(i) : i == k ? 0.5f * (sv(k) + sv(k + 1)) : sv(i + 1);
            assertEquals(want, block[i], 1e-5f, "sample " + i);
        }
        assertTrue(maxJump(block, 480) < 0.045f, "max jump " + maxJump(block, 480));
    }

    @Test void driftBelowLowWaterInsertsAnInterpolatedSample() {
        RemoteVoices.Voice v = bare();
        v.audible = true;
        sine(v, 2000, 0);
        float[] block = new float[480];
        for (int i = 0; i < 3; i++) assertTrue(v.read(block, 480));   // 2000 → 560
        float prevLast = block[479];
        assertEquals(560, v.buffered());
        assertTrue(v.read(block, 480));
        assertEquals(560 - 479, v.buffered());
        assertEquals(1, v.stretches);
        int base = 1440, k = 240;
        for (int i = 0; i < 480; i++) {
            float want = i < k ? sv(base + i) : i == k ? 0.5f * (sv(base + k - 1) + sv(base + k)) : sv(base + i - 1);
            assertEquals(want, block[i], 1e-5f, "sample " + i);
        }
        assertNotEquals(block[k - 1], block[k], "inserted sample is interpolated, not a repeat");
        assertNotEquals(block[k + 1], block[k]);
        assertTrue(Math.abs(block[0] - prevLast) < 0.035f);
        assertTrue(maxJump(block, 480) < 0.035f, "max jump " + maxJump(block, 480));
    }

    @Test void lastResortTrimFadesAcrossTheCut() {
        RemoteVoices.Voice v = bare();
        v.audible = true;
        float[] all = new float[960], block = new float[480];
        int ph = sine(v, 2000, 0);
        assertTrue(v.read(block, 480));
        System.arraycopy(block, 0, all, 0, 480);
        sine(v, 5000, ph);                       // 一下涌进来：超过 HARD_WATER
        assertTrue(v.buffered() > RemoteVoices.HARD_WATER);
        assertTrue(v.read(block, 480));
        System.arraycopy(block, 0, all, 480, 480);
        assertEquals(1, v.trims);
        assertEquals(RemoteVoices.TRIM_TARGET - (480 - RemoteVoices.FADE), v.buffered());
        assertTrue(maxJump(all, 960) < 0.05f, "click at trim: max jump " + maxJump(all, 960));
    }

    @Test void underrunFadesOutInsteadOfHardZero() {
        RemoteVoices.Voice v = bare();
        v.audible = true;
        // 用常数 0.5：硬归零会是 0.5 的跳变
        fill(v, 2000, 0.5f);
        float[] all = new float[5 * 480], block = new float[480];
        for (int r = 0; r < 5; r++) {
            assertTrue(v.read(block, 480), "read " + r);
            System.arraycopy(block, 0, all, r * 480, 480);
        }
        assertEquals(1, v.underruns);
        assertEquals(0f, all[all.length - 1], 0f);
        assertTrue(maxJump(all, all.length) < 0.01f, "click at underrun: max jump " + maxJump(all, all.length));
        assertFalse(v.read(block, 480), "unprimed after underrun");
    }

    @Test void readPathAllocatesNothing() {
        var mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        LiveCaptureRingTest.assumeAllocCounting(mx);
        RemoteVoices.Voice v = bare();
        v.audible = true;
        float[] src = new float[480], block = new float[480];
        long tid = Thread.currentThread().getId();
        Runnable cycle = () -> {
            int a = v.buffered();
            int n = a > 5000 ? 0 : a < 1500 ? 1500 : 480;   // 让水位来回扫过各个分支
            v.ring.write(src, 0, Math.min(n, 480));
            if (n > 480) v.ring.write(src, 0, 480);
            v.read(block, 480);
        };
        // 预热要够长：同类里别的测试（burstyOutput…）先把 read 按另一种分支比例编译过，这里会再编译一次（一次性的几 KB，不是每块分配）
        for (int i = 0; i < 200_000; i++) cycle.run();
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 50_000; i++) cycle.run();
        long alloc = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(alloc <= 1024, "allocated " + alloc);
    }

    @Test void realOpusRoundTripIsAudible() {
        UUID u = player(5);
        positions.put(5, Vec3.ZERO);
        java.util.List<dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioUp> up = new java.util.ArrayList<>();
        LiveCapture.Packetizer pk = new LiveCapture.Packetizer(dev.riffcraft.jam.codec.OpusCodec.encoder(LiveCapture.BITRATE)::encode, up::add);
        pk.startStream(3);
        float[] f = new float[960];
        int ph = 0;
        double sumSq = 0;
        int counted = 0;
        float[] block = new float[480];
        long t = 0;
        for (int pkt = 0; pkt < 50; pkt++) {
            for (int k = 0; k < 2; k++) {
                for (int i = 0; i < 960; i++, ph++) f[i] = (float) (0.5 * Math.sin(2 * Math.PI * 440 * ph / 48000.0));
                pk.frame(f);
            }
            var u2 = up.remove(up.size() - 1);
            voices.offer(new LiveAudioDown(5, u2.seq(), u2.streamEpoch(), u2.frames()), t);
            for (int half = 0; half < 2; half++) {
                voices.decodeTick(t + half * 20 * MS);
                voices.updatePositions(positions::get, Vec3.ZERO);
                for (int b = 0; b < 2; b++) {
                    boolean has = voices.voice(5).read(block, 480);
                    if (pkt >= 25 && has) for (float x : block) { sumSq += x * x; counted++; }
                }
            }
            t += 40 * MS;
        }
        assertEquals(u, voices.voice(5).uuid());
        assertTrue(counted > 10_000, "too little audio: " + counted);
        double rms = Math.sqrt(sumSq / counted);
        assertTrue(rms > 0.25 && rms < 0.45, "rms " + rms + " (sine rms 0.354)");
    }

    @Test void audibleVoiceReadsAfterPriming() {
        player(5);
        positions.put(5, Vec3.ZERO);            // 只有可听的路才解码
        stream(5, 1, 0, 10, 0);
        RemoteVoices.Voice v = voices.voice(5);
        float[] block = new float[256];
        assertTrue(v.read(block, 256));
    }

    @Test void clearAllReleasesEverythingOnLevelChangeOrLogout() {
        player(5);
        player(6);
        voices.offer(pkt(5, 0, 1), 0);
        voices.offer(pkt(6, 0, 1), 0);
        voices.decodeTick(0);
        assertEquals(2, bus.sources().length);
        voices.offer(pkt(5, 2, 1), 10 * MS);   // 清理前已在队列里的旧包也作废
        voices.clearAll();
        voices.decodeTick(20 * MS);
        assertEquals(0, bus.sources().length);
        assertNull(voices.voice(5));
    }

    @Test void trackedVoicesAreCapped() {
        for (int id = 1; id <= RemoteVoices.MAX_TRACKED + 5; id++) {
            player(id);
            voices.offer(pkt(id, 0, 1), 0);
        }
        voices.decodeTick(0);
        assertEquals(RemoteVoices.MAX_TRACKED, bus.sources().length);
    }

    // ---------------- 只解码可听的路（Concentus 的分配最多 8 路）

    @Test void inaudibleVoiceIsNotDecodedButKeepsReceiving() {
        player(5);
        stream(5, 1, 0, 10, 0);                 // 没有位置 → 一直不可听
        RemoteVoices.Voice v = voices.voice(5);
        assertNotNull(v, "still tracked (packets keep arriving)");
        assertFalse(v.decoding(), "no decoder while inaudible");
        assertEquals(0, v.buffered(), "nothing decoded");
        assertTrue(v.jb.depthMs() > 0, "packets still pushed into the jitter buffer");
    }

    @Test void becomingAudibleResetsTheJitterBuffer() {
        player(5);
        long t = stream(5, 1, 0, 10, 0);        // 不可听期间攒在抖动缓冲里的包
        RemoteVoices.Voice v = voices.voice(5);
        assertEquals(0, v.jbResets);
        positions.put(5, new Vec3(1, 0, 0));
        voices.updatePositions(positions::get, Vec3.ZERO);
        voices.decodeTick(t);
        assertEquals(1, v.jbResets, "old packets dropped when the voice becomes audible");
        assertTrue(v.decoding());
        t = stream(5, 1, 20, 10, t);            // 新包照常出声
        assertTrue(v.buffered() >= 960, "buffered " + v.buffered());
        // 变回不可听：释放解码器
        positions.remove(5);
        voices.updatePositions(positions::get, Vec3.ZERO);
        voices.decodeTick(t);
        assertFalse(v.decoding());
    }

    @Test void atMostEightVoicesDecode() {
        long t = 0;
        for (int id = 1; id <= 12; id++) {
            player(id);
            positions.put(id, new Vec3(id * 2, 0, 0));
        }
        for (int i = 0; i < 10; i++) {
            for (int id = 1; id <= 12; id++) voices.offer(pkt(id, 2 * i, 1), t);
            voices.decodeTick(t);
            voices.updatePositions(positions::get, Vec3.ZERO);
            voices.decodeTick(t + 20 * MS);
            t += 40 * MS;
        }
        assertEquals(12, voices.voices().length);
        assertEquals(RemoteVoices.MAX_MIXED, voices.decodingCount());
        for (int id = 9; id <= 12; id++) assertFalse(voices.voice(id).decoding(), "voice " + id);
    }

    /** 回环测试里同一个包到两次：抖动缓冲去重并记 jbDup；不会变成环上的"拉长"（stretch），诊断里也没有含糊的 dups。 */
    @Test void doubleDeliveredPacketsAreJitterBufferDuplicatesNotRingStretches() {
        player(5);
        positions.put(5, new Vec3(1, 0, 0));
        long t = 0;
        for (int i = 0; i < 10; i++) {
            assertTrue(voices.offer(pkt(5, 2 * i, 1), t));
            assertTrue(voices.offer(pkt(5, 2 * i, 1), t));
            voices.decodeTick(t);
            voices.updatePositions(positions::get, Vec3.ZERO);
            voices.decodeTick(t + 20 * MS);
            t += 40 * MS;
        }
        RemoteVoices.Voice v = voices.voice(5);
        assertEquals(20, v.jb.duplicateFrames);
        assertEquals(0, v.stretches);
        String d = v.diagnostics();
        assertTrue(d.contains(" jbDup=20"), d);
        assertTrue(d.contains(" ringStretch=0") && d.contains(" ringSqueeze=0"), d);
        assertFalse(d.contains(" dups=") || d.contains(" drops="), d);
    }

    /**
     * Windows 回环 R2 的 "dups=480"：不是重复的包，是环的"拉长"——读的那一刻环里不到 LOW_WATER，就少读 1 个样本、插 1 个插值样本。
     * 解码每 20 ms 写 960，输出按设备周期（这里 1024 帧）一口气读 2~3 块：起播相位不巧时，锯齿的谷底低于 LOW_WATER。
     * 每拉长一次谷底抬高 1 个样本，抬够了就停：总数有界（≤ 一帧），之后不再涨，也没有欠载。
     */
    @Test void burstyOutputRaisesTheRingFloorOnceThenStretchingStops() {
        int worst = 0, sawStretch = 0;
        for (int phase = 0; phase < 1024; phase += 32) {
            RemoteVoices.Voice v = bare();
            v.audible = true;
            float[] block = new float[480], frame = new float[960];
            int sinePhase = 0;
            long reads = -100;   // 输出线程早就在跑（这一路起播前 read 返回 false）
            int at30s = -1;
            for (int t = -48000; t < 48000 * 60; t++) {
                if (t >= 0 && t % 960 == 0) {   // 复用数组：别让这个测试的几百 MB 垃圾干扰同类里的零分配测试
                    for (int i = 0; i < 960; i++) frame[i] = sv(sinePhase + i);
                    sinePhase += 960;
                    assertEquals(960, v.ring.write(frame, 0, 960));
                }
                if (Math.floorMod(t, 1024) == phase) {
                    long due = (long) (Math.floorDiv(t, 1024) + 1) * 1024 + 960;   // 设备混完这一周期后、队列补到约 2 块
                    while (reads * 480 < due) { v.read(block, 480); reads++; }
                }
                if (t == 48000 * 30) at30s = v.stretches;
            }
            assertEquals(at30s, v.stretches, "stretching stops once the floor is raised (phase " + phase + ")");
            assertTrue(v.stretches <= 960, "bounded by one frame: " + v.stretches + " (phase " + phase + ")");
            assertEquals(0, v.underruns, "phase " + phase);
            assertEquals(0, v.squeezes, "phase " + phase);
            worst = Math.max(worst, v.stretches);
            if (v.stretches > 0) sawStretch++;
        }
        assertTrue(sawStretch > 0, "some start phases need stretching");
        System.out.println("burstyOutput: worst stretches=" + worst + ", phases that stretched=" + sawStretch);
    }
}
