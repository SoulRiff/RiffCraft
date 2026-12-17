package dev.riffcraft.test;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 端到端延迟测试钩子里的纯逻辑：开关解析（无属性时完全不启用）、时钟、咔哒生成、起音检测、事件环、合成后端。 */
class TestHooksPureTest {

    // ---------------- 开关

    @Test
    void inertWhenNoPropertiesSet() {
        TestConfig c = TestConfig.parse(k -> null);
        assertFalse(c.enabled());
        assertFalse(c.sender());
        assertFalse(c.receiver());
        // 单元测试 JVM 没设 -Driffcraft.test.role：全局开关关着
        assertNull(System.getProperty("riffcraft.test.role"));
        assertFalse(TestConfig.ACTIVE);
        assertFalse(TestConfig.CURRENT.enabled());
    }

    @Test
    void loopbackRoleIsBothSenderAndReceiver() {
        TestConfig c = TestConfig.parse(Map.of("role", "loopback")::get);
        assertTrue(c.enabled());
        assertTrue(c.sender());
        assertTrue(c.receiver());
        assertTrue(c.loopback());
        assertFalse(TestConfig.parse(Map.of("role", "sender")::get).loopback());
        assertFalse(TestConfig.parse(Map.of("role", "sender")::get).receiver());
        assertFalse(TestConfig.parse(Map.of("role", "receiver")::get).sender());
    }

    @Test
    void serverLoopbackOnlyWhenExplicitlyTrue() {
        assertFalse(TestConfig.parseLoopback(k -> null));
        assertFalse(TestConfig.parseLoopback(Map.of("loopback", "yes")::get));
        assertTrue(TestConfig.parseLoopback(Map.of("loopback", "TRUE")::get));
        assertNull(System.getProperty("riffcraft.test.loopback"));
        assertFalse(TestConfig.SERVER_LOOPBACK);
    }

    /** J2 录音台冒烟：只有发送端（含 loopback）且明确写 desk=true 才开；没设角色时整个钩子都不加载。 */
    @Test
    void deskSmokeOnlyWhenExplicitlyRequestedOnASender() {
        assertFalse(TestConfig.parse(k -> null).deskSmoke());
        assertFalse(TestConfig.parse(Map.of("role", "loopback")::get).deskSmoke());
        assertTrue(TestConfig.parse(Map.of("role", "loopback", "desk", "true")::get).deskSmoke());
        assertTrue(TestConfig.parse(Map.of("role", "sender", "desk", "TRUE")::get).deskSmoke());
        assertFalse(TestConfig.parse(Map.of("role", "receiver", "desk", "true")::get).deskSmoke(), "receiver never plays");
        assertFalse(TestConfig.parse(Map.of("desk", "true")::get).deskSmoke(), "no role: inert");
        assertFalse(TestConfig.parse(Map.of("role", "loopback", "desk", "yes")::get).deskSmoke());
        assertNull(System.getProperty("riffcraft.test.desk"));
    }

    @Test
    void shotsOnlyOnASender() {
        assertFalse(TestConfig.parse(Map.of("shots", "true")::get).shotsSmoke(), "no role: inert");
        assertFalse(TestConfig.parse(Map.of("shots", "true")::get).enabled());
        assertTrue(TestConfig.parse(Map.of("role", "sender", "shots", "true")::get).shotsSmoke());
        assertTrue(TestConfig.parse(Map.of("role", "loopback", "shots", "TRUE")::get).shotsSmoke());
        assertFalse(TestConfig.parse(Map.of("role", "receiver", "shots", "true")::get).shotsSmoke());
        assertFalse(TestConfig.parse(Map.of("role", "sender", "shots", "yes")::get).shotsSmoke());
        assertFalse(TestConfig.parse(Map.of("role", "sender")::get).shotsSmoke());
    }

    @Test
    void unknownRoleIsInert() {
        assertFalse(TestConfig.parse(Map.of("role", "both")::get).enabled());
        assertFalse(TestConfig.parse(Map.of("role", "")::get).enabled());
    }

    @Test
    void parsesRolesAndDefaults() {
        TestConfig s = TestConfig.parse(Map.of("role", " Sender ")::get);
        assertTrue(s.sender());
        assertEquals(1.0, s.clickHz());
        assertEquals(0, s.durationSec());
        assertTrue(s.quit());
        assertEquals(5.0, s.clickMs());
        assertEquals(2000.0, s.clickFreq());
        assertEquals(-6.0, s.clickDbfs());
        assertEquals(0, s.netJitterMs());
        TestConfig r = TestConfig.parse(Map.of("role", "receiver", "clickHz", "2", "durationSec", "75", "quit", "false",
                "netJitterMs", "40", "idleQuitSec", "8")::get);
        assertTrue(r.receiver());
        assertEquals(2.0, r.clickHz());
        assertEquals(75, r.durationSec());
        assertFalse(r.quit());
        assertEquals(40, r.netJitterMs());
        assertEquals(8, r.idleQuitSec());
        assertEquals(0, s.idleQuitSec());
    }

    @Test
    void badNumbersFallBackOrClamp() {
        TestConfig c = TestConfig.parse(Map.of("role", "sender", "clickHz", "abc", "clickDbfs", "+12", "durationSec", "-5")::get);
        assertEquals(1.0, c.clickHz());
        assertEquals(0.0, c.clickDbfs());
        assertEquals(0, c.durationSec());
    }

    // ---------------- 时钟

    @Test
    void clockTracksWallClockInMicros() {
        Instant a = Instant.now();
        long t = TestClock.epochMicros();
        Instant b = Instant.now();
        long lo = a.getEpochSecond() * 1_000_000L + a.getNano() / 1000 - 2000;
        long hi = b.getEpochSecond() * 1_000_000L + b.getNano() / 1000 + 2000;
        assertTrue(t >= lo && t <= hi, "epochMicros within 2 ms of Instant.now()");
        long n = System.nanoTime();
        assertEquals(1000, TestClock.toEpochMicros(n + 1_000_000L) - TestClock.toEpochMicros(n));
    }

    // ---------------- 咔哒

    @Test
    void clickGeneratorShapeAndPeriod() {
        ClickGenerator g = new ClickGenerator(48000f, 1.0, 5.0, 2000.0, -6.0);
        assertEquals(48000, g.periodSamples());
        assertEquals(240, g.clickSamples());
        assertEquals(0.501, g.amplitude(), 0.001);
        float[] b = new float[256];
        assertEquals(0, g.fill(b, 256));              // 第一个咔哒从第 0 个样本开始
        assertEquals(0f, b[0]);                        // 相位 0
        float peak = 0;
        for (int i = 0; i < 240; i++) peak = Math.max(peak, Math.abs(b[i]));
        assertEquals(g.amplitude(), peak, 1e-3);
        for (int i = 240; i < 256; i++) assertEquals(0f, b[i]);
        // 下一个咔哒在第 48000 个样本：187 块 × 256 = 47872，再 128 个样本后
        int starts = 0, at = -1, blocks = 0;
        for (int k = 1; k < 200; k++) {
            int s = g.fill(b, 256);
            if (s >= 0) { starts++; at = s; blocks = k; break; }
        }
        assertEquals(1, starts);
        assertEquals(187, blocks);
        assertEquals(128, at);
        assertEquals(2, g.clicks());
    }

    @Test
    void clickGeneratorSilentBetweenClicks() {
        ClickGenerator g = new ClickGenerator(48000f, 4.0, 5.0, 2000.0, -6.0);
        float[] b = new float[12000];
        g.fill(b, 12000);
        for (int i = 240; i < 12000; i++) assertEquals(0f, b[i], "sample " + i);
    }

    // ---------------- 起音检测

    private static float[] stereo(float[] mono) {
        float[] s = new float[mono.length * 2];
        for (int i = 0; i < mono.length; i++) { s[2 * i] = mono[i]; s[2 * i + 1] = mono[i] * 0.5f; }
        return s;
    }

    @Test
    void detectsOnsetAfterSilenceAtExactFrame() {
        OnsetDetector d = new OnsetDetector(48000f, 2, 0.05f, 50, 300);
        float[] m = new float[480];
        assertEquals(-1, d.process(stereo(m), 480));
        m[123] = 0.3f;
        m[124] = -0.4f;
        assertEquals(123, d.process(stereo(m), 480));
    }

    @Test
    void gradualRiseThroughMiddleBandStillCounts() {
        // 解码后的起音：48 个样本（1 ms）从 0 线性爬到 0.3，中途经过 quiet..threshold 的中间电平
        OnsetDetector d = new OnsetDetector(48000f, 2, 0.05f, 50, 300);
        float[] m = new float[480];
        assertEquals(-1, d.process(stereo(m), 480));
        for (int i = 0; i < 48; i++) m[200 + i] = 0.3f * i / 47f;
        int expect = -1;
        for (int i = 0; i < 480 && expect < 0; i++) if (m[i] >= 0.05f) expect = i;
        assertEquals(expect, d.process(stereo(m), 480));
    }

    @Test
    void longMiddleLevelBreaksSilence() {
        OnsetDetector d = new OnsetDetector(48000f, 1, 0.05f, 50, 300);
        float[] m = new float[4800];
        java.util.Arrays.fill(m, 0.03f);   // 100 ms 中间电平（嗡声）
        m[4000] = 0.5f;
        assertEquals(-1, d.process(m, 4800));
    }

    @Test
    void refractoryAndTailsDoNotRetrigger() {
        OnsetDetector d = new OnsetDetector(48000f, 1, 0.05f, 50, 300);
        // 一个衰减的尾巴：0.5 → 每块 ×0.7，持续 10 块（100 ms）
        float[] b = new float[480];
        int hits = 0;
        float a = 0.5f;
        for (int k = 0; k < 10; k++, a *= 0.7f) {
            java.util.Arrays.fill(b, a * ((k & 1) == 0 ? 1 : -1));
            if (d.process(b, 480) >= 0) hits++;
        }
        assertEquals(1, hits);
        // 再静 50 ms 以上、过了不应期：下一个咔哒能检测到
        java.util.Arrays.fill(b, 0f);
        for (int k = 0; k < 30; k++) assertEquals(-1, d.process(b, 480));
        b[10] = 0.2f;
        assertEquals(10, d.process(b, 480));
    }

    @Test
    void noOnsetWithoutPrecedingSilence() {
        OnsetDetector d = new OnsetDetector(48000f, 1, 0.05f, 50, 10);
        float[] loud = new float[480];
        java.util.Arrays.fill(loud, 0.3f);
        assertEquals(0, d.process(loud, 480));          // 开头算静过
        for (int k = 0; k < 20; k++) assertEquals(-1, d.process(loud, 480));   // 一直响：不再触发
    }

    @Test
    void belowThresholdIsIgnored() {
        OnsetDetector d = new OnsetDetector(48000f, 1, 0.05f, 50, 300);
        float[] b = new float[480];
        java.util.Arrays.fill(b, 0.04f);
        assertEquals(-1, d.process(b, 480));
    }

    @Test
    void detectsGeneratedClicksOncePerPeriod() {
        ClickGenerator g = new ClickGenerator(48000f, 2.0, 5.0, 2000.0, -6.0);
        OnsetDetector d = new OnsetDetector(48000f, 1, 0.05f, 50, 300);
        float[] b = new float[480];
        List<Long> at = new ArrayList<>();
        for (int k = 0; k < 400; k++) {   // 4 s
            g.fill(b, 480);
            int o = d.process(b, 480);
            if (o >= 0) at.add((long) k * 480 + o);
        }
        assertEquals(8, at.size());
        for (int i = 1; i < at.size(); i++) assertEquals(24000, at.get(i) - at.get(i - 1), 2);
    }

    // ---------------- 事件环

    @Test
    void eventRingFifoAndOverflow() {
        EventRing r = new EventRing(4, 3);
        long[] e = new long[6];
        assertFalse(r.poll(e));
        for (int i = 0; i < 4; i++) assertTrue(r.put(i, i * 10, i * 100, 9, 9, 9));
        assertFalse(r.put(99, 0, 0, 0, 0, 0));
        assertEquals(1, r.dropped());
        for (int i = 0; i < 4; i++) {
            assertTrue(r.poll(e));
            assertEquals(i, e[0]);
            assertEquals(i * 10, e[1]);
            assertEquals(i * 100, e[2]);
        }
        assertFalse(r.poll(e));
        assertTrue(r.put(5, 0, 0, 0, 0, 0));   // 绕回
        assertTrue(r.poll(e));
        assertEquals(5, e[0]);
    }

    // ---------------- 合成后端

    @Test
    void syntheticBackendPacesInRealTimeAndStampsClicks() throws Exception {
        EventRing tx = new EventRing(64, 3);
        TestConfig cfg = TestConfig.parse(Map.of("role", "sender", "clickHz", "20")::get);   // 每 50 ms 一个
        SyntheticClickBackend b = new SyntheticClickBackend(cfg, tx);
        b.open("", "", 240);   // 5 ms 一块
        float[] out = new float[240];
        long t0 = System.nanoTime();
        for (int i = 0; i < 40; i++) assertTrue(b.readBlock(0, 1f, out));   // 200 ms
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        assertTrue(ms >= 190 && ms < 600, "paced ~200 ms, was " + ms);
        long[] e = new long[6];
        List<long[]> ev = new ArrayList<>();
        while (tx.poll(e)) ev.add(e.clone());
        assertEquals(4, ev.size());
        for (int i = 1; i < 4; i++) assertEquals(ev.get(0)[0] + i, ev.get(i)[0]);   // 序号连续（跨后端实例不从 0 重来）
        for (int i = 1; i < 4; i++) {
            long d = ev.get(i)[1] - ev.get(i - 1)[1];
            assertTrue(d > 30_000 && d < 150_000, "click spacing ~50 ms, was " + d + " us");
        }
        assertEquals("synthetic-click", b.openedInput());
        b.writeBlock(out, 1f, 1f);   // 不出声、不抛
        b.close();
    }

    @Test
    void syntheticBackendAppliesInputGain() throws Exception {
        TestConfig cfg = TestConfig.parse(Map.of("role", "sender")::get);
        SyntheticClickBackend b = new SyntheticClickBackend(cfg, new EventRing(8, 3));
        b.open("", "", 64);
        float[] out = new float[64];
        b.readBlock(0, 0.5f, out);
        float peak = 0;
        for (float v : out) peak = Math.max(peak, Math.abs(v));
        assertTrue(peak > 0.2f && peak <= 0.26f, "half of −6 dBFS, was " + peak);
    }
}
