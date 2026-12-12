package dev.riffcraft.jam.client;

import com.sun.management.ThreadMXBean;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;

class RemoteMixTest {

    /** 输出恒定值的测试源。 */
    private static final class Const implements RemoteMix.MixSource {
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

    /**
     * 输出线程的调用时刻抖动（每次比理想时刻晚 0～8 ms）、一次写 480 或 1440 帧：总线的时间线按样本数往前走，
     * 不把抖动传给声源——第一秒之后每块的时刻和理想时刻差在死区（1 ms）内，相邻两块正好差一块的时长。
     */
    @Test void sharedClockIgnoresPacingJitter() {
        java.util.Random rnd = new java.util.Random(7);
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        long origin = 9_000_000_000L;
        long[] clock = {0};
        bus.setServerClock(() -> clock[0]);
        ChunkClockProbe p = new ChunkClockProbe(bus);
        bus.add(p);
        long frames = 0;
        float[] out = new float[2 * 1440];
        java.util.List<long[]> pairs = new java.util.ArrayList<>();   // (理想时刻, 块时刻)
        while (frames < 48_000 * 20) {
            int n = rnd.nextBoolean() ? 480 : 1440;
            long ideal = origin + frames * 1_000_000_000L / 48_000;
            clock[0] = ideal + (long) (rnd.nextDouble() * 8_000_000);
            int before = p.seen.size();
            bus.mix(out, n);
            for (int k = 0; before + k < p.seen.size(); k++) pairs.add(new long[]{ideal + k * 10_000_000L, p.seen.get(before + k)});
            frames += n;
        }
        for (int i = 100; i < pairs.size(); i++) {   // 第 1 秒之后
            long[] q = pairs.get(i);
            assertEquals(q[0], q[1], RemoteMix.CLOCK_DEADBAND_NANOS, "chunk " + i);
            assertEquals(10_000_000, pairs.get(i)[1] - pairs.get(i - 1)[1], 2, "steady step at " + i);
        }
    }

    /** 本机声卡比服务器快 / 慢 100 ppm、调用时刻抖动 0～6 ms，放 10 分钟：时间线一直在 2 ms 内，两台之间 < 10 ms，不跳。 */
    @Test void sharedClockFollowsDriftSmoothly() {
        double[] fast = simulateBusDrift(+100, 1), slow = simulateBusDrift(-100, 2);
        for (int s = 2; s < fast.length; s++) {
            assertTrue(Math.abs(fast[s]) < 2_000_000, "fast client off by " + fast[s] / 1e6 + " ms at " + s + " s");
            assertTrue(Math.abs(slow[s]) < 2_000_000, "slow client off by " + slow[s] / 1e6 + " ms at " + s + " s");
            assertTrue(Math.abs(fast[s] - slow[s]) < 10_000_000);
        }
    }

    /** 返回每秒检查点上"块时刻 − 那块真正对应的服务器时刻"（纳秒）；同时检查相邻块的步长不跳。 */
    private static double[] simulateBusDrift(double ppm, long seed) {
        java.util.Random rnd = new java.util.Random(seed);
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        long origin = 9_000_000_000L;
        long[] clock = {0};
        bus.setServerClock(() -> clock[0]);
        ChunkClockProbe p = new ChunkClockProbe(bus);
        bus.add(p);
        double deviceRate = 48_000.0 * (1 + ppm * 1e-6);
        int seconds = 600;
        double[] err = new double[seconds];
        float[] out = new float[960];
        long prev = Long.MIN_VALUE;
        for (long i = 0; i < (long) (seconds * deviceRate / 480); i++) {
            long ideal = origin + (long) (i * 480 / deviceRate * 1e9);   // 这一块真正在服务器时间的什么时候
            clock[0] = ideal + (long) (rnd.nextDouble() * 6_000_000);
            bus.mix(out, 480);
            long got = p.seen.get(p.seen.size() - 1);
            p.seen.clear();
            if (prev != Long.MIN_VALUE && i > 100) {
                long step = got - prev;
                assertTrue(Math.abs(step - 10_000_000) <= 60_000, "jump of " + (step - 10_000_000) + " ns at block " + i);
            }
            prev = got;
            int sec = (int) (i * 480 / deviceRate);
            if (sec < seconds) err[sec] = got - ideal;
        }
        return err;
    }

    /** 输出停过一阵（或换了服务器）：时钟差超过 100 ms 直接重新锚定。 */
    @Test void sharedClockReanchorsAfterGap() {
        RemoteMix.Bus bus = new RemoteMix.Bus(480);
        long[] clock = {1_000_000_000L};
        bus.setServerClock(() -> clock[0]);
        ChunkClockProbe p = new ChunkClockProbe(bus);
        bus.add(p);
        float[] out = new float[960];
        for (int i = 0; i < 10; i++) { bus.mix(out, 480); clock[0] += 10_000_000L; }
        clock[0] += 500_000_000L;
        bus.mix(out, 480);
        assertEquals(clock[0], p.seen.get(p.seen.size() - 1));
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
}
