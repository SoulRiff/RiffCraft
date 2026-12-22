package dev.riffcraft.jam.client;

import com.sun.management.ThreadMXBean;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;

class RemoteMixTest {

    /** 输出恒定值的测试源。 */
    private static class Const implements RemoteMix.MixSource {
        final float v;
        volatile Vec3 pos;
        Const(float v, Vec3 pos) { this.v = v; this.pos = pos; }
        @Override public boolean read(float[] block, int frames) {
            for (int i = 0; i < frames; i++) block[i] = v;
            return true;
        }
        @Override public Vec3 position() { return pos; }
    }

    private static RemoteMix.Listener at(double x, double y, double z, float yaw, float gain) {
        return new RemoteMix.Listener(x, y, z, yaw, gain);
    }

    @Test void attenuationEndpointsAndMonotonic() {
        assertEquals(1.0, RemoteMix.attenuation(0), 1e-12);
        assertEquals(0.0, RemoteMix.attenuation(48), 1e-12);
        assertEquals(0.0, RemoteMix.attenuation(100), 1e-12);
        assertEquals(1.0, RemoteMix.attenuation(-1), 1e-12);
        double prev = 1.0;
        for (double d = 0.05; d <= 48.0; d += 0.05) {
            double a = RemoteMix.attenuation(d);
            assertTrue(a <= prev, "not monotonic at " + d);
            assertTrue(a >= 0 && a <= 1);
            prev = a;
        }
        assertTrue(RemoteMix.attenuation(24) > 0 && RemoteMix.attenuation(24) < 1);
    }

    @Test void listenerGainCombinesVolumesAndHonoursHearOthers() {
        assertEquals(0.5f * 0.8f * 1.5f, RemoteMix.listenerGain(true, 0.5, 0.8, 1.5), 1e-6f);
        assertEquals(0f, RemoteMix.listenerGain(false, 1, 1, 2), 0f);
        assertEquals(0f, RemoteMix.listenerGain(true, 0, 1, 1), 0f);
    }

    @Test void gainIsZeroWhenHearOthersOff() {
        RemoteMix.Bus bus = new RemoteMix.Bus(256);
        bus.add(new Const(0.5f, new Vec3(1, 0, 0)));
        bus.setListener(at(0, 0, 0, 0, RemoteMix.listenerGain(false, 1, 1, 1)));
        float[] out = new float[2 * 128];
        bus.mix(out, 128);
        for (float v : out) assertEquals(0f, v, 0f);
    }

    @Test void sourceTapSeesRawPcmEvenWhenListenerGainIsZero() {
        // 测试钩子：主音量 0（听者增益 0）时混音输出是静音，但每路的原始 PCM 照样交给 SourceTap
        RemoteMix.Bus bus = new RemoteMix.Bus(256);
        Const c = new Const(0.5f, new Vec3(30, 0, 0));
        bus.add(c);
        bus.setListener(at(0, 0, 0, 0, RemoteMix.listenerGain(true, 0, 1, 1)));
        float[] seen = new float[1];
        int[] calls = new int[1];
        bus.setSourceTap((s, block, frames, has) -> {
            assertSame(c, s);
            assertTrue(has);
            assertEquals(128, frames);
            seen[0] = block[0];
            calls[0]++;
        });
        float[] out = new float[2 * 128];
        bus.mix(out, 128);
        for (float v : out) assertEquals(0f, v, 0f);
        assertEquals(1, calls[0]);
        assertEquals(0.5f, seen[0], 0f);   // 没有乘距离衰减或增益
        bus.setSourceTap(null);
        bus.mix(out, 128);
        assertEquals(1, calls[0]);
    }

    @Test void panFollowsListenerYaw() {
        // yaw 0 = 面朝 +Z（南）：右手边是 -X（西）
        RemoteMix.Bus bus = new RemoteMix.Bus(64);
        bus.add(new Const(0.2f, new Vec3(-5, 0, 0)));
        float[] out = new float[2 * 64];
        bus.setListener(at(0, 0, 0, 0f, 1f));
        bus.mix(out, 64);
        assertTrue(out[1] > out[0] * 4, "west source should be on the right when facing south: L=" + out[0] + " R=" + out[1]);
        // yaw 180 = 面朝 -Z（北）：西边在左手
        bus.setListener(at(0, 0, 0, 180f, 1f));
        bus.mix(out, 64);
        assertTrue(out[0] > out[1] * 4, "west source should be on the left when facing north: L=" + out[0] + " R=" + out[1]);
        // yaw 90 = 面朝 -X（西）：正前方，左右相等
        bus.setListener(at(0, 0, 0, 90f, 1f));
        bus.mix(out, 64);
        assertEquals(out[0], out[1], 1e-5f);
    }

    @Test void panValues() {
        assertEquals(1.0, RemoteMix.pan(-1, 0, 0f), 1e-9);    // 面南，西 = 右
        assertEquals(-1.0, RemoteMix.pan(1, 0, 0f), 1e-9);    // 面南，东 = 左
        assertEquals(0.0, RemoteMix.pan(0, 1, 0f), 1e-9);     // 正前方
        assertEquals(0.0, RemoteMix.pan(0, 0, 0f), 1e-9);     // 重合
    }

    @Test void twoSourcesSumAndClipSafely() {
        RemoteMix.Bus bus = new RemoteMix.Bus(32);
        Vec3 here = new Vec3(0, 0, 0);
        Const a = new Const(0.3f, here), b = new Const(0.25f, here);
        bus.add(a);
        bus.add(b);
        bus.setListener(at(0, 0, 0, 0f, 1f));
        float[] out = new float[64];
        bus.mix(out, 32);
        for (float v : out) assertEquals(0.55f, v, 1e-5f);   // 居中：两路各 ×1，相加

        bus.add(new Const(0.9f, here));
        bus.mix(out, 32);
        for (float v : out) assertTrue(v <= 1f && v >= -1f, "clipped " + v);
        assertEquals(1f, out[0], 0f);

        bus.remove(a);
        bus.remove(b);
        bus.add(new Const(Float.NaN, here));
        bus.mix(out, 32);
        for (float v : out) assertFalse(Float.isNaN(v));
    }

    @Test void sourcesBeyondRangeOrWithoutPositionAreSilent() {
        RemoteMix.Bus bus = new RemoteMix.Bus(32);
        bus.add(new Const(0.5f, new Vec3(60, 0, 0)));
        bus.add(new Const(0.5f, null));
        bus.setListener(at(0, 0, 0, 0f, 1f));
        float[] out = new float[64];
        java.util.Arrays.fill(out, 7f);   // mix 覆盖写，不是累加
        bus.mix(out, 32);
        for (float v : out) assertEquals(0f, v, 0f);
    }

    @Test void blocksLargerThanScratchAreChunked() {
        RemoteMix.Bus bus = new RemoteMix.Bus(16);
        bus.add(new Const(0.25f, new Vec3(0, 0, 0)));
        bus.setListener(at(0, 0, 0, 0f, 1f));
        float[] out = new float[2 * 100];
        bus.mix(out, 100);
        for (float v : out) assertEquals(0.25f, v, 1e-6f);
    }

    @Test void addRemoveIsCopyOnWrite() {
        RemoteMix.Bus bus = new RemoteMix.Bus(16);
        Const a = new Const(0.1f, Vec3.ZERO);
        bus.add(a);
        RemoteMix.MixSource[] snap = bus.sources();
        bus.add(new Const(0.2f, Vec3.ZERO));
        assertEquals(1, snap.length);
        assertEquals(2, bus.sources().length);
        bus.add(a);   // 重复添加无效
        assertEquals(2, bus.sources().length);
        bus.remove(a);
        assertEquals(1, bus.sources().length);
    }

    /** 本机声源（节拍器）：不按距离衰减、不乘"其他玩家音量"（关掉"听见其他玩家"也照样响），居中、按 localGain 混。 */
    @Test void localSourceIgnoresDistanceAndOtherPlayersVolume() {
        RemoteMix.Bus bus = new RemoteMix.Bus(64);
        RemoteMix.MixSource local = new RemoteMix.MixSource() {
            @Override public boolean read(float[] block, int frames) {
                for (int i = 0; i < frames; i++) block[i] = 0.25f;
                return true;
            }
            @Override public Vec3 position() { return null; }
            @Override public boolean local() { return true; }
        };
        bus.add(local);
        assertTrue(bus.hasLocalSource());
        bus.setListener(new RemoteMix.Listener(1000, 0, 1000, 90f, RemoteMix.listenerGain(false, 1, 1, 1), 1f));
        float[] out = new float[2 * 32];
        bus.mix(out, 32);
        for (float v : out) assertEquals(0.25f, v, 1e-6, "full level, centred");
        bus.setListener(new RemoteMix.Listener(0, 0, 0, 0f, 1f, 0.5f));
        bus.mix(out, 32);
        for (float v : out) assertEquals(0.125f, v, 1e-6, "scaled by the local gain only");
        bus.remove(local);
        assertFalse(bus.hasLocalSource());
        bus.add(new Const(0.1f, Vec3.ZERO));
        assertFalse(bus.hasLocalSource());
    }

    /**
     * 投影声源（录音台音轨）：照样按距离衰减、做声像，但乘的是 projectionGain（主音量 × 唱片机），
     * 不乘"其他玩家音量"，关掉"听见其他玩家"也照样响。
     */
    @Test void projectionSourceUsesRecordsGainNotOtherPlayers() {
        assertEquals(0.5f * 0.8f, RemoteMix.projectionGain(0.5, 0.8), 1e-6f);
        assertEquals(0f, RemoteMix.projectionGain(0, 1), 0f);
        RemoteMix.Bus bus = new RemoteMix.Bus(64);
        RemoteMix.MixSource proj = new RemoteMix.MixSource() {
            @Override public boolean read(float[] block, int frames) {
                for (int i = 0; i < frames; i++) block[i] = 0.25f;
                return true;
            }
            @Override public Vec3 position() { return new Vec3(0, 0, 24); }   // 正前方 24 格
            @Override public boolean projection() { return true; }
        };
        bus.add(proj);
        assertTrue(bus.hasProjectionSource());
        float[] out = new float[2 * 32];
        double att = RemoteMix.attenuation(24);
        // 关掉"听见其他玩家"、其他玩家音量 0：远程增益为 0，投影照样按 projectionGain 响
        bus.setListener(new RemoteMix.Listener(0, 0, 0, 0f, RemoteMix.listenerGain(false, 1, 1, 0), 0f,
                RemoteMix.projectionGain(1, 0.5)));
        bus.mix(out, 32);
        for (float v : out) assertEquals((float) (0.25 * att * 0.5), v, 1e-6, "attenuated, centred, × master × records");
        // 远程增益再大也不影响投影
        bus.setListener(new RemoteMix.Listener(0, 0, 0, 0f, 3f, 0f, 0f));
        bus.mix(out, 32);
        for (float v : out) assertEquals(0f, v, 0f, "records slider at 0 silences projections");
        // 声像：声源在听者右边 → 右声道更响
        bus.setListener(new RemoteMix.Listener(0, 0, 24, 0f, 0f, 0f, 1f));   // 面朝 +Z，声源在原点 → 正后方
        bus.mix(out, 32);
        assertEquals(out[0], out[1], 1e-6, "behind = centred");
        bus.setListener(new RemoteMix.Listener(10, 0, 24, 0f, 0f, 0f, 1f));   // 声源在 −X = 面朝 +Z 时的右边
        bus.mix(out, 32);
        assertTrue(out[1] > out[0], "panned right");
        bus.remove(proj);
        assertFalse(bus.hasProjectionSource());
    }

    // ---------------- 共享时钟：每次 mix 读一次服务器时钟，各块 = 基准 + 块偏移

    private static final long NPF = 1_000_000_000L / 48_000;   // 每帧约 20833 ns（取整，测试容差够用）

    /** 记下每次 read 时总线给的块服务器时刻。 */
    private static final class ChunkClockProbe implements RemoteMix.MixSource {
        final RemoteMix.Bus bus;
        final java.util.List<Long> seen = new java.util.ArrayList<>();
        ChunkClockProbe(RemoteMix.Bus bus) { this.bus = bus; }
        @Override public boolean read(float[] block, int frames) { seen.add(bus.chunkServerNanos()); return false; }
        @Override public Vec3 position() { return null; }
    }

    @Test void chunkServerTimeIsCallBasePlusOffset() {
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        long[] clock = {5_000_000_000L};
        int[] reads = {0};
        bus.setServerClock(() -> { reads[0]++; return clock[0]; });
        ChunkClockProbe p = new ChunkClockProbe(bus);
        bus.add(p);
        bus.mix(new float[2 * 1440], 1440);
        assertEquals(1, reads[0], "the server clock is read once per mix call");
        assertEquals(3, p.seen.size());
        for (int k = 0; k < 3; k++) assertEquals(5_000_000_000L + k * 10_000_000L, p.seen.get(k), 2, "chunk " + k);
    }

    @Test void chunkServerTimeUnknownWithoutClock() {
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        ChunkClockProbe p = new ChunkClockProbe(bus);
        bus.add(p);
        bus.mix(new float[960], 480);
        assertEquals(Long.MIN_VALUE, p.seen.get(0));
    }

    /** 记下每块的块时刻、"块时刻 → 出声"和真正的出声时刻（设备流里的位置）。 */
    private static final class EarProbe implements RemoteMix.MixSource {
        final RemoteMix.Bus bus;
        final FakeOutputDevice dev;
        /** (块时刻, 块时刻 + 出声提前量, 这次 mix 第 0 帧在设备流里的位置)；第 i 块在设备流里的位置是 i × 480。 */
        final java.util.List<long[]> seen = new java.util.ArrayList<>();
        EarProbe(RemoteMix.Bus bus, FakeOutputDevice dev) { this.bus = bus; this.dev = dev; }
        @Override public boolean read(float[] block, int frames) {
            long t = bus.chunkServerNanos();
            seen.add(new long[]{t, t + bus.chunkEarLeadMicros() * 1000L, dev.blockFrame});
            return false;
        }
        @Override public Vec3 position() { return null; }
    }

    /**
     * 输出线程的调用时刻抖动（每 30 ms 一次、再晚 0～8 ms）、冷启动一口气排满 5 块、一次写 480 或 1440 帧：
     * 块时刻从第一块起就严格每块 +10 ms（不往回拉、不重复），每块的"块时刻 + 出声提前量"正好是它真正出声的时刻。
     */
    @Test void sharedClockIgnoresPacingJitter() {
        for (int write : new int[]{480, 1440}) {
            java.util.Random rnd = new java.util.Random(7);
            RemoteMix.Bus bus = new RemoteMix.Bus(480);
            long[] clock = {9_000_000_000L};
            long origin = clock[0];
            bus.setServerClock(() -> clock[0]);
            FakeOutputDevice dev = new FakeOutputDevice(bus, 48_000.0, 20_000_000L, 5);
            dev.writeFrames = write;
            EarProbe p = new EarProbe(bus, dev);
            bus.add(p);
            long pumpBase = origin;
            for (int k = 0; k < 700; k++) {   // 约 21 秒
                clock[0] = pumpBase + (long) (rnd.nextDouble() * 8_000_000);
                dev.pump(clock[0]);
                pumpBase += 30_000_000L;
            }
            for (int i = 1; i < p.seen.size(); i++) {
                assertEquals(10_000_000L, p.seen.get(i)[0] - p.seen.get(i - 1)[0], 2, "write " + write + ": step at chunk " + i);
            }
            for (int i = 0; i < p.seen.size(); i++) {
                long heard = dev.heardAt((long) i * 480);   // 第 i 块在设备流里的位置
                assertEquals(heard, p.seen.get(i)[1], 5_000, "write " + write + ": chunk " + i + " ear lead is exact");
            }
            assertEquals(20_000_000L, bus.heardLeadNanos(), 1_000_000, "smoothed heard lead = device latency");
        }
    }

    /** 本机声卡比服务器快 / 慢 100 ppm、调用时刻抖动 0～6 ms，放 10 分钟：出声时刻和块时刻之差一直在锚定值 ±2 ms 内，步长不跳。 */
    @Test void sharedClockFollowsDriftSmoothly() {
        for (double ppm : new double[]{+100, -100}) {
            java.util.Random rnd = new java.util.Random(ppm > 0 ? 1 : 2);
            RemoteMix.Bus bus = new RemoteMix.Bus(480);
            long[] clock = {9_000_000_000L};
            bus.setServerClock(() -> clock[0]);
            FakeOutputDevice dev = new FakeOutputDevice(bus, 48_000.0 * (1 + ppm * 1e-6), 20_000_000L, 5);
            EarProbe p = new EarProbe(bus, dev);
            bus.add(p);
            long pumpBase = clock[0];
            for (int k = 0; k < 20_000; k++) {   // 600 秒
                clock[0] = pumpBase + (long) (rnd.nextDouble() * 6_000_000);
                dev.pump(clock[0]);
                pumpBase += 30_000_000L;
            }
            long k0 = dev.heardAt(0) - p.seen.get(0)[0];
            for (int i = 1; i < p.seen.size(); i++) {
                long[] q = p.seen.get(i);
                long ear = dev.heardAt((long) i * 480) - q[0];
                assertEquals(k0, ear, 2_000_000, ppm + " ppm: heard − chunk time drifted at chunk " + i);
                long step = q[0] - p.seen.get(i - 1)[0];
                assertEquals(10_000_000L, step, 50_000 + 2, ppm + " ppm: no jumps at chunk " + i);
            }
        }
    }

    /**
     * 输出停过一阵（调用之间隔了比混的帧数多 100 ms 以上）：停的时候没有声音，没有连续性要保护，直接重新锚定——
     * 哪怕只隔 500 ms，也不能慢慢追几十秒、一直不在网格上。
     */
    @Test void sharedClockReanchorsAfterOutputGap() {
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        long[] clock = {1_000_000_000L};
        bus.setServerClock(() -> clock[0]);
        ChunkClockProbe p = new ChunkClockProbe(bus);
        bus.add(p);
        float[] out = new float[960];
        for (int i = 0; i < 10; i++) { bus.mix(out, 480); clock[0] += 10_000_000L; }
        clock[0] += 500_000_000L;   // 输出停了 500 ms
        bus.mix(out, 480);
        assertEquals(clock[0], p.seen.get(p.seen.size() - 1), "re-anchored after the gap");
    }

    /** 输出（重新）打开时 resetClock：下一次 mix 直接锚定到读数。 */
    @Test void resetClockReanchorsOnNextMix() {
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        long[] clock = {1_000_000_000L};
        bus.setServerClock(() -> clock[0]);
        ChunkClockProbe p = new ChunkClockProbe(bus);
        bus.add(p);
        float[] out = new float[960];
        for (int i = 0; i < 10; i++) { bus.mix(out, 480); clock[0] += 10_000_000L; }
        clock[0] += 30_000_000L;   // 新设备：读数比时间线快 30 ms（不算间隔）
        bus.resetClock();
        bus.mix(out, 480);
        assertEquals(clock[0], p.seen.get(p.seen.size() - 1));
    }

    /** 连续运行中慢慢累积的偏差（服务器比声卡快 0.4%，累积到 500 ms 以上）：一直平滑追，从不跳。 */
    @Test void continuousDriftSlewsEvenWhenLarge() {
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        long[] clock = {1_000_000_000L};
        bus.setServerClock(() -> clock[0]);
        ChunkClockProbe p = new ChunkClockProbe(bus);
        bus.add(p);
        float[] out = new float[960];
        for (int i = 0; i < 15_000; i++) {   // 150 秒：累积 600 ms
            bus.mix(out, 480);
            clock[0] += 10_040_000L;
        }
        for (int i = 1; i < p.seen.size(); i++) {
            long step = p.seen.get(i) - p.seen.get(i - 1);
            assertEquals(10_000_000L, step, 50_000 + 2, "slews, never jumps (chunk " + i + ")");
        }
    }

    @Test void mixAllocatesNothing() {
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        LiveCaptureRingTest.assumeAllocCounting(mx);
        long tid = Thread.currentThread().getId();
        RemoteMix.Bus bus = new RemoteMix.Bus(512);
        for (int i = 0; i < 8; i++) bus.add(new Const(0.05f, new Vec3(i * 3 - 10, 1, i)));
        bus.setListener(at(0, 0, 0, 37f, 0.8f));
        long[] clock = {1_000_000_000L};
        bus.setServerClock(() -> clock[0] += 10_000_000L);   // 共享时钟也不分配
        float[] out = new float[2 * 480];
        for (int i = 0; i < 20_000; i++) bus.mix(out, 480);
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 20_000; i++) bus.mix(out, 480);
        long used = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(used <= 1024, "allocated " + used + " bytes");
    }

    // ---------------- 音箱路由（录音台回放）

    /** 带路由的投影声源：输出恒定值，route 可换。 */
    private static final class Routed implements RemoteMix.MixSource {
        final float v;
        final RemoteMix.RouteFade fade = new RemoteMix.RouteFade();
        volatile Vec3 pos;
        volatile SpeakerRoute route;
        int reads;
        Routed(float v, Vec3 pos) { this.v = v; this.pos = pos; }
        @Override public boolean read(float[] block, int frames) {
            reads++;
            for (int i = 0; i < frames; i++) block[i] = v;
            return true;
        }
        @Override public Vec3 position() { return pos; }
        @Override public boolean projection() { return true; }
        @Override public SpeakerRoute route() { return route; }
        @Override public RemoteMix.RouteFade fade() { return fade; }
    }

    private static RemoteMix.Listener proj(double x, double y, double z) {
        return new RemoteMix.Listener(x, y, z, 0f, 0f, 0f, 1f);
    }

    @Test void routeMixesFromBothSpeakers() {
        // yaw 0：右手方向是 -X。左音箱在 +X，右音箱在 -X；听者站在右音箱旁，只有左音箱有增益
        RemoteMix.Bus bus = new RemoteMix.Bus(256);
        Routed s = new Routed(0.5f, new Vec3(-4, 0, 1));   // 投影位置在听者右手边：路由时必须被忽略
        s.route = new SpeakerRoute(new Vec3(3, 0, 0), new Vec3(-3, 0, 0), 1f, 0f, false);
        bus.add(s);
        bus.setListener(proj(-3, 0, 1));
        float[] out = new float[2 * 128];
        bus.mix(out, 128);
        assertTrue(out[0] > 0.1f, "left speaker is audible");
        assertTrue(out[1] < out[0] * 0.2f, "and it comes from the left: right channel " + out[1] + " vs left " + out[0]);
        assertEquals(1, s.reads, "read once per block even with two positions");
        // 对照：不走路由时按投影位置（听者右手边）出声，右声道更响
        s.route = null;
        bus.mix(out, 128);   // 这一块在过渡
        bus.mix(out, 128);
        assertTrue(out[1] > out[0], "projection position is on the right");
    }

    @Test void routeMixesBothSpeakersWithTheirOwnPan() {
        RemoteMix.Bus bus = new RemoteMix.Bus(256);
        Routed s = new Routed(0.5f, new Vec3(0, 0, 50));
        s.route = new SpeakerRoute(new Vec3(3, 0, 0), new Vec3(-3, 0, 0), 0.7071f, 0.7071f, false);
        bus.add(s);
        bus.setListener(proj(0, 0, 1));
        float[] out = new float[2 * 128];
        bus.mix(out, 128);
        assertEquals(out[0], out[1], 1e-5f, "symmetric speakers, centered listener");
        assertTrue(out[0] > 0.1f);
    }

    @Test void recorderHearsSpeakersUnattenuated() {
        float[] near = new float[2 * 128], far = new float[2 * 128], faraway = new float[2 * 128];
        for (int run = 0; run < 3; run++) {
            RemoteMix.Bus bus = new RemoteMix.Bus(256);
            Routed s = new Routed(0.5f, Vec3.ZERO);
            boolean un = run != 2;
            s.route = new SpeakerRoute(new Vec3(0, 0, 0), new Vec3(0, 0, 0), 0.7071f, 0.7071f, un);
            bus.add(s);
            bus.setListener(proj(0, 0, run == 0 ? 1 : 20));
            bus.mix(run == 0 ? near : run == 1 ? far : faraway, 128);
        }
        assertEquals(near[0], far[0], 1e-6f, "20 blocks away is as loud as 1 block");
        assertTrue(near[0] > 0.1f);
        assertTrue(faraway[0] < near[0] * 0.5f, "without the flag distance still attenuates");
    }

    @Test void routeChangeRampsWithoutClicks() {
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        Routed s = new Routed(0.5f, new Vec3(0, 0, 3));
        bus.add(s);
        bus.setListener(proj(0, 0, 0));
        float[] out = new float[2 * 480];
        float[] all = new float[2 * 480 * 4];
        int n = 0;
        for (int b = 0; b < 4; b++) {
            if (b == 1) s.route = new SpeakerRoute(new Vec3(4, 0, 0), new Vec3(-4, 0, 0), 1f, 0f, false);   // 路由接入
            if (b == 2) s.route = new SpeakerRoute(new Vec3(4, 0, 0), new Vec3(-2, 0, 0), 0.9f, 0.3f, false);   // 增益和位置都动
            if (b == 3) s.route = null;   // 退回投影
            bus.mix(out, 480);
            System.arraycopy(out, 0, all, n, out.length);
            n += out.length;
        }
        float maxStep = 0f;
        for (int i = 2; i < all.length; i++) {
            maxStep = Math.max(maxStep, Math.abs(all[i] - all[i - 2]));
            assertTrue(Math.abs(all[i - 1]) >= 0f);
        }
        assertTrue(maxStep < 0.01f, "no click across route changes: " + maxStep);
        // 切换中途一直有声音（不掉到全静音）
        for (int i = 0; i < 480 * 4; i++) assertTrue(all[2 * i] + all[2 * i + 1] > 0.05f, "silent at frame " + i);
    }

    @Test void routedSourceWithoutRouteMixesLikeABareProjection() {
        float[] a = new float[2 * 128], b = new float[2 * 128];
        RemoteMix.Bus b1 = new RemoteMix.Bus(256), b2 = new RemoteMix.Bus(256);
        b1.add(new Routed(0.5f, new Vec3(5, 0, 7)));
        b2.add(new Const(0.5f, new Vec3(5, 0, 7)) { @Override public boolean projection() { return true; } });
        b1.setListener(proj(1, 0, 2));
        b2.setListener(proj(1, 0, 2));
        b1.mix(a, 128);
        b2.mix(b, 128);
        assertArrayEquals(b, a, 0f);
    }

    @Test void routedMixAllocatesNothing() {
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        LiveCaptureRingTest.assumeAllocCounting(mx);
        long tid = Thread.currentThread().getId();
        RemoteMix.Bus bus = new RemoteMix.Bus(512);
        Routed s = new Routed(0.05f, new Vec3(2, 1, 3));
        s.route = new SpeakerRoute(new Vec3(3, 0, 0), new Vec3(-3, 0, 0), 0.8f, 0.6f, false);
        bus.add(s);
        bus.setListener(proj(0, 0, 0));
        float[] out = new float[2 * 480];
        for (int i = 0; i < 20_000; i++) bus.mix(out, 480);
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 20_000; i++) { if (i == 10_000) s.route = null; bus.mix(out, 480); }
        long used = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(used <= 1024, "allocated " + used + " bytes");
    }
}
