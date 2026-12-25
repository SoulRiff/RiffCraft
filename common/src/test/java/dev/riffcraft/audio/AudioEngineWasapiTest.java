package dev.riffcraft.audio;

import dev.riffcraft.audio.io.AudioBackend;
import dev.riffcraft.audio.io.LatencyEstimate;
import dev.riffcraft.audio.io.wasapi.CrashSentinel;
import dev.riffcraft.audio.io.wasapi.ExclusiveLockouts;
import dev.riffcraft.audio.io.wasapi.WasapiMode;
import dev.riffcraft.audio.io.wasapi.WasapiNotice;
import dev.riffcraft.audio.io.wasapi.FakeWasapi;
import dev.riffcraft.audio.io.wasapi.WasapiBackend;
import dev.riffcraft.audio.io.wasapi.WasapiIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 引擎接入 WASAPI（假绑定层）：运行、暂存/恢复、退回 OpenAL、崩溃哨兵、断开/卡住、锁定与重试、K 菜单设备列表。 */
class AudioEngineWasapiTest {
    private static final String IN = "Microphone (JAM BUDDY II)", OUT = "Speakers (JAM BUDDY II)";
    private static final List<String> FALLBACK_LIST = List.of("", "OpenAL Soft on Fallback");
    @TempDir Path dir;

    /** "OpenAL" 替身：一直读到静音块。 */
    static final class FallbackFake implements AudioBackend {
        static final AtomicInteger opens = new AtomicInteger();
        @Override public void open(String i, String o, int b) { opens.incrementAndGet(); }
        @Override public boolean readBlock(int ch, float g, float[] out) throws Exception { Thread.sleep(2); return true; }
        @Override public void writeBlock(float[] m, float l, float r) {}
        @Override public LatencyEstimate latency() { return LatencyEstimate.UNKNOWN; }
        @Override public String name() { return "OpenAL"; }
        @Override public String warning() { return ""; }
        @Override public void close() {}
    }

    private final AtomicInteger created = new AtomicInteger();
    private volatile long ackTimeoutMs = 2000;

    private Path lock() { return dir.resolve("riffcraft-wasapi.lock"); }
    private Path enumLock() { return dir.resolve("riffcraft-wasapi-enum.lock"); }
    private Path lockouts() { return dir.resolve(ExclusiveLockouts.FILE_NAME); }

    private AudioEngine engine(FakeWasapi f) {
        AudioEngine e = new AudioEngine();
        e.testWasapiFactory = () -> { created.incrementAndGet(); return new WasapiBackend(f, ackTimeoutMs, 500); };
        e.testWasapiApi = () -> f;
        e.testBackendFactory = FallbackFake::new;
        e.testFallbackLister = input -> FALLBACK_LIST;
        e.wasapiSentinel = new CrashSentinel(lock(), System::nanoTime);
        e.wasapiEnumSentinel = new CrashSentinel(enumLock(), System::nanoTime);
        e.wasapiLockouts = new ExclusiveLockouts(lockouts());
        // 假绑定层的循环一直欠载（没有真时钟）：看门狗默认关掉，只在专门的测试里打开
        e.wasapiWatchdog = false;
        FallbackFake.opens.set(0);
        return e;
    }

    private static void waitFor(java.util.function.BooleanSupplier c) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) fail("timed out");
            Thread.sleep(5);
        }
    }

    private static void start(AudioEngine e) { start(e, "", "", 128); }

    private static void start(AudioEngine e, String in, String out, int block) {
        e.start(in, out, "wasapi", 0, block, 1, 1, -100);
    }

    @Test
    void runsOnWasapiArmsTheSentinelAndDisarmsOnStop() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        assertTrue(e.backendName().startsWith("WASAPI"), e.backendName());
        assertTrue(e.isRunning());
        assertTrue(Files.exists(lock()), "armed during the first 5 s");
        assertEquals(0, FallbackFake.opens.get());
        e.stop();
        waitFor(e::devicesKept);
        assertFalse(Files.exists(lock()), "disarmed when stopped");
        start(e);
        waitFor(() -> "OK".equals(e.status()) && e.isRunning());
        assertEquals(1, created.get(), "resumed from park, not re-created");
        e.stop();
        waitFor(e::devicesKept);
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** I5：DSP 采样率跟着设备走（44.1 kHz 的设备就按 44100 处理）。 */
    @Test
    void dspRateFollowsA441kDevice() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.captureMix = FakeWasapi.mix(44100, 2);
        f.renderMix = FakeWasapi.mix(44100, 2);
        f.exclusiveKinds = java.util.EnumSet.noneOf(dev.riffcraft.audio.io.wasapi.WasapiFormat.Kind.class);
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        assertEquals(44100f, e.dspRate());
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    @Test
    void wasapiFailureFallsBackToOpenAlWithReasonButIsRetriedNextTime() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.fail("createEnumerator", WasapiIds.E_NOINTERFACE);
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> FallbackFake.opens.get() == 1 && "OK".equals(e.status()));
        assertEquals("OpenAL", e.backendName());
        assertTrue(e.warning().contains("WASAPI"), e.warning());
        assertFalse(Files.exists(lock()));
        e.stop();
        waitFor(() -> !e.isRunning());
        // I6：普通失败不锁定：下次开始照样再试 WASAPI
        f.clearFail("createEnumerator");
        start(e);
        waitFor(() -> created.get() == 2 && "OK".equals(e.status()) && e.backendName().startsWith("WASAPI"));
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** 失败后再成功：重试按钮收起，K 菜单设备列表回到 WASAPI 的名字。 */
    @Test
    void laterSuccessClearsTheFailedStateAndRestoresTheWasapiDeviceList() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.fail("createEnumerator", WasapiIds.E_NOINTERFACE);
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> FallbackFake.opens.get() == 1 && "OK".equals(e.status()));
        assertTrue(e.wasapiNeedsRetry());
        assertEquals(FALLBACK_LIST, e.inputDevices("wasapi"));
        e.stop();
        waitFor(() -> !e.isRunning());
        f.clearFail("createEnumerator");
        start(e);
        waitFor(() -> created.get() == 2 && "OK".equals(e.status()) && e.backendName().startsWith("WASAPI"));
        assertFalse(e.wasapiNeedsRetry());
        waitFor(() -> e.inputDevices("wasapi").contains("Microphone (JAM BUDDY II)"));
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** 改独占开关（clearWasapiFailure）清掉失败状态但不动崩溃保护；retryWasapi() 才解除。 */
    @Test
    void clearingTheFailureKeepsCrashProtection() throws Exception {
        Files.writeString(lock(), "wasapi-init\n");
        AudioEngine e = engine(new FakeWasapi());
        e.inputDevices("wasapi");
        assertTrue(e.wasapiNeedsRetry());
        e.clearWasapiFailure();
        assertTrue(e.wasapiCrashNotice());
        e.retryWasapi();
        assertFalse(e.wasapiCrashNotice());
        assertFalse(e.wasapiNeedsRetry());
    }

    /** I6：只有"卡死"（打开等不到应答）才在本次游戏里锁定；改设置或 retryWasapi() 解除。 */
    @Test
    void hangLocksOutUntilSettingsChangeOrRetry() throws Exception {
        FakeWasapi f = new FakeWasapi();
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean blockOnce = new AtomicBoolean(true);
        f.onCreateEnumerator = () -> {
            if (blockOnce.getAndSet(false)) {
                try { release.await(); } catch (InterruptedException ignored) { }
            }
        };
        ackTimeoutMs = 300;
        AudioEngine e = engine(f);
        try {
            start(e);
            waitFor(() -> FallbackFake.opens.get() == 1 && "OK".equals(e.status()));
            e.stop();
            waitFor(() -> !e.isRunning());
            start(e);   // 同一套设置：不再试 WASAPI
            waitFor(() -> FallbackFake.opens.get() >= 1 && "OK".equals(e.status()) && e.isRunning());
            Thread.sleep(100);
            assertEquals(1, created.get());
            e.stop();
            waitFor(() -> !e.isRunning());
            start(e, "", "", 256);   // 改了缓冲：解除锁定
            waitFor(() -> created.get() == 2 && "OK".equals(e.status()) && e.backendName().startsWith("WASAPI"));
            e.stop();
            waitFor(() -> !e.isRunning());
            // 再锁一次，然后用 retryWasapi() 解除
            blockOnce.set(true);
            start(e);
            waitFor(() -> created.get() == 3 && "OK".equals(e.status()) && "OpenAL".equals(e.backendName()));
            e.stop();
            waitFor(() -> !e.isRunning());
            e.retryWasapi();
            start(e);
            waitFor(() -> created.get() == 4 && "OK".equals(e.status()) && e.backendName().startsWith("WASAPI"));
            e.stop();
        } finally {
            release.countDown();
        }
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    @Test
    void leftOverLockSkipsWasapiForThisRunAndRaisesTheNotice() throws Exception {
        Files.writeString(lock(), "wasapi-init\n");
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> FallbackFake.opens.get() == 1 && "OK".equals(e.status()));
        assertEquals(0, created.get(), "WASAPI not attempted after a crash");
        assertTrue(e.wasapiCrashNotice());
        assertFalse(Files.exists(lock()));
        e.stop();
        start(e);
        waitFor(() -> FallbackFake.opens.get() >= 1 && "OK".equals(e.status()) && e.isRunning());
        assertEquals(0, created.get());
        e.stop();
        // I3：K 菜单设备列表也不碰 WASAPI
        assertEquals(FALLBACK_LIST, e.inputDevices("wasapi"));
        assertEquals(0, f.enumerators.get());
    }

    @Test
    void leftOverEnumerationLockAlsoDisablesWasapi() throws Exception {
        Files.writeString(enumLock(), "wasapi-init\n");
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        assertEquals(FALLBACK_LIST, e.inputDevices("wasapi"));
        assertTrue(e.wasapiCrashNotice());
        assertEquals(0, f.enumerators.get());
    }

    /** I3：原生枚举期间武装哨兵（独立的锁文件），完成后解除；结果缓存。 */
    @Test
    void deviceListingIsGuardedByTheSentinelAndCached() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AtomicBoolean lockSeen = new AtomicBoolean();
        f.onEnumerate = () -> lockSeen.set(Files.exists(enumLock()));
        AudioEngine e = engine(f);
        List<String> in = e.inputDevices("wasapi");
        waitFor(() -> e.inputDevices("wasapi").contains("Microphone (JAM BUDDY II)"));
        assertTrue(lockSeen.get(), "sentinel armed during native enumeration");
        waitFor(e::wasapiListingIdle);
        assertFalse(Files.exists(enumLock()), "disarmed after enumeration");
        assertNotNull(in);
        waitFor(() -> f.totalLive() == 0);
    }

    /** I3 / M13：枚举很慢时 K 菜单（渲染线程）不会被卡住：先给备用列表，之后给缓存。 */
    @Test
    void slowEnumerationNeverBlocksTheCaller() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.onEnumerate = () -> { try { Thread.sleep(800); } catch (InterruptedException ignored) { } };
        AudioEngine e = engine(f);
        long t0 = System.nanoTime();
        List<String> first = e.inputDevices("wasapi");
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms < 600, "blocked " + ms + " ms");
        assertEquals(FALLBACK_LIST, first);
        waitFor(() -> e.inputDevices("wasapi").contains("Microphone (JAM BUDDY II)"));
        waitFor(e::wasapiListingIdle);
    }

    /** Task 3 复查 #3：枚举超时一次之后，本次游戏里 K 菜单一直用备用列表，不再起新的枚举。 */
    @Test
    void afterOneEnumerationTimeoutNoMoreEnumerationsStart() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.onEnumerate = () -> { try { Thread.sleep(600); } catch (InterruptedException ignored) { } };
        AudioEngine e = engine(f);
        e.wasapiEnumTimeoutMs = 100;
        assertEquals(FALLBACK_LIST, e.inputDevices("wasapi"));
        waitFor(e::wasapiListingIdle);
        int n = f.enumerators.get();
        assertTrue(n >= 1);
        Thread.sleep(700);   // 卡住的那次已经结束，缓存也不该被它填上
        assertEquals(FALLBACK_LIST, e.inputDevices("wasapi"));
        assertEquals(FALLBACK_LIST, e.outputDevices("wasapi"));
        Thread.sleep(100);
        assertEquals(n, f.enumerators.get(), "no new enumeration after a timeout");
        assertTrue(e.wasapiListingIdle());
    }

    @Test
    void healthyAfterFiveSecondsDeletesTheLockWhileRunning() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        e.wasapiSentinel = new CrashSentinel(lock(), () -> System.nanoTime() - 10_000_000_000L);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        waitFor(() -> !Files.exists(lock()));
        assertTrue(e.isRunning());
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** M2：DEVICE_INVALIDATED（格式变了 / 被别的程序独占）先按名字重开一次，成功就接着弹。 */
    @Test
    void invalidatedDeviceIsReopenedByNameOnce() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        start(e, IN, OUT, 128);
        waitFor(() -> "OK".equals(e.status()));
        f.onCreateEnumerator = () -> f.renderHr = WasapiIds.S_OK;   // 重开时设备又好了
        f.renderHr = WasapiIds.AUDCLNT_E_DEVICE_INVALIDATED;
        waitFor(() -> created.get() == 2);
        Thread.sleep(200);
        assertTrue(e.isRunning());
        assertEquals("OK", e.status());
        assertEquals(0, FallbackFake.opens.get());
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** M2 / I4：设备真的没了（重开时按名字找不到）→ 报断开，不退回 OpenAL、不锁定 WASAPI。 */
    @Test
    void goneDeviceReportsDisconnectedWithoutFallbackOrLockOut() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        start(e, IN, OUT, 128);
        waitFor(() -> "OK".equals(e.status()));
        f.onCreateEnumerator = () -> f.renderDevices.removeIf(d -> d.name().equals(OUT));
        f.renderHr = WasapiIds.AUDCLNT_E_DEVICE_INVALIDATED;
        waitFor(() -> "gui.riffcraft.device_disconnected".equals(e.status()));
        waitFor(() -> !e.isRunning());
        assertEquals(0, FallbackFake.opens.get());
        waitFor(() -> f.totalLive() == 0);
        assertFalse(e.devicesKept(), "a disconnected stream is closed, not parked");
        // 插回去再开始：照样用 WASAPI
        f.onCreateEnumerator = null;
        f.renderHr = WasapiIds.S_OK;
        f.renderDevices.add(new dev.riffcraft.audio.io.wasapi.MMDeviceEnumerator.DeviceInfo("ren-1", OUT));
        int c = created.get();
        start(e, IN, OUT, 128);
        waitFor(() -> created.get() == c + 1 && "OK".equals(e.status()) && e.backendName().startsWith("WASAPI"));
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** 终审 #1：暂存期间 Minecraft 换了输出设备：键变了 → 关掉暂存流、按新的判断重开（两个方向）。 */
    @Test
    void minecraftDeviceChangeWhileParkedReopensWithTheNewGateDecision() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        java.util.concurrent.atomic.AtomicReference<String> mc = new java.util.concurrent.atomic.AtomicReference<>("OpenAL Soft on " + OUT);
        e.setMinecraftOutputDevice(mc::get);
        // 游戏在接口上：渲染不能独占
        start(e, IN, OUT, 128);
        waitFor(() -> "OK".equals(e.status()) && e.wasapiState().active() != null);
        assertNotEquals(dev.riffcraft.audio.io.wasapi.WasapiMode.EXCLUSIVE, e.wasapiState().active().render());
        e.stop();
        waitFor(e::devicesKept);
        // 游戏挪到别的设备：现在允许独占，暂存流必须重开
        mc.set("OpenAL Soft on Speakers (Realtek)");
        start(e, IN, OUT, 128);
        waitFor(() -> created.get() == 2 && "OK".equals(e.status()) && e.isRunning() && e.wasapiState().active() != null);
        assertEquals(dev.riffcraft.audio.io.wasapi.WasapiMode.EXCLUSIVE, e.wasapiState().active().render());
        e.stop();
        waitFor(e::devicesKept);
        // 游戏又挪回接口：独占必须被挡住
        mc.set("OpenAL Soft on " + OUT);
        start(e, IN, OUT, 128);
        waitFor(() -> created.get() == 3 && "OK".equals(e.status()) && e.isRunning() && e.wasapiState().active() != null);
        assertNotEquals(dev.riffcraft.audio.io.wasapi.WasapiMode.EXCLUSIVE, e.wasapiState().active().render());
        e.stop();
        waitFor(e::devicesKept);
        // 设备没变：照样从暂存恢复
        start(e, IN, OUT, 128);
        waitFor(() -> "OK".equals(e.status()) && e.isRunning());
        assertEquals(3, created.get(), "unchanged key resumes the parked stream");
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    @Test
    void eventTimeoutReopensOnceThenReportsStalled() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        f.waitMode = 1;
        waitFor(() -> "gui.riffcraft.input_stalled".equals(e.status()));
        assertEquals(2, created.get(), "reopened once before giving up");
        waitFor(() -> !e.isRunning());
        waitFor(() -> f.totalLive() == 0);
    }

    /** I4：卡住后重开失败 → 报 input_stalled，不悄悄换成 OpenAL。 */
    @Test
    void failedStallReopenReportsStalledNotOpenAl() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        f.onCreateEnumerator = () -> f.fail("createEnumerator", WasapiIds.E_NOINTERFACE);
        f.waitMode = 1;
        waitFor(() -> "gui.riffcraft.input_stalled".equals(e.status()));
        waitFor(() -> !e.isRunning());
        assertEquals(0, FallbackFake.opens.get());
        waitFor(() -> f.totalLive() == 0);
    }

    /**
     * 看门狗：独占采集一直爆音（假绑定层一直欠载）→ 记下"采集设备独占不稳定"（存盘）→ 走原来的重开路径，采集改共享低延迟
     * → K 菜单状态行的原因是 EXCLUSIVE_UNSTABLE、重试按钮出现、提示消息只给一次 → "重试 WASAPI"清掉锁定（文件也删掉）。
     */
    @Test
    void watchdogLocksOutTheUnstableExclusiveSideAndReopensShared() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.exclusiveCaptureFlags = dev.riffcraft.audio.io.wasapi.WasapiIds.AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY;   // 像 iVCam：独占时每包都丢
        AudioEngine e = engine(f);
        e.wasapiWatchdog = true;
        e.wasapiClock = fastClock(8);   // 第一个完整窗口在约 4 s（看门狗时间）：加速，免得测试等太久
        start(e);   // 默认设备：渲染本来就不独占，只有采集独占
        waitFor(() -> created.get() == 2 && "OK".equals(e.status()) && e.isRunning() && e.wasapiState().active() != null
                && e.wasapiState().active().capture() == WasapiMode.SHARED_LOW);
        assertTrue(Files.exists(lockouts()), "lock-out persisted");
        assertTrue(new ExclusiveLockouts(lockouts()).isLocked(true, "Microphone (Realtek)"));
        assertEquals(WasapiNotice.Reason.EXCLUSIVE_UNSTABLE, e.wasapiState().active().degraded());
        assertEquals(0, FallbackFake.opens.get(), "stays on WASAPI");
        assertTrue(e.wasapiNeedsRetry());
        assertEquals(new AudioEngine.UnstableNotice("Microphone (Realtek)", "message.riffcraft.wasapi_unstable"), e.takeWasapiUnstableNotice());
        assertNull(e.takeWasapiUnstableNotice(), "notice shown once");
        Thread.sleep(2000);   // 共享了：看门狗不再管，不会再重开
        assertEquals(2, created.get());
        e.stop();
        waitFor(e::devicesKept);
        e.retryWasapi();
        assertFalse(Files.exists(lockouts()));
        assertFalse(e.wasapiNeedsRetry());
        e.wasapiWatchdog = false;
        f.exclusiveCaptureFlags = null;
        start(e);   // 锁定清掉了：暂存的共享流不能直接恢复，要重新试独占
        waitFor(() -> created.get() == 3 && "OK".equals(e.status()) && e.isRunning() && e.wasapiState().active() != null);
        assertEquals(WasapiMode.EXCLUSIVE, e.wasapiState().active().capture());
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** 声卡在独占周期下取得太慢（看门狗时钟快 16 倍 = 播出的只有应有的一小部分）：3 → 5 → 10 ms，还不行才锁定独占、改共享。 */
    @Test
    void slowExclusiveRenderTriesLongerPeriodsBeforeShared() throws Exception {
        assertEquals(5, AudioEngine.nextRenderFloorMs(3.02, 0));
        assertEquals(10, AudioEngine.nextRenderFloorMs(221 / 44.1, 5));
        assertEquals(0, AudioEngine.nextRenderFloorMs(10, 10));
        assertEquals(10, AudioEngine.nextRenderFloorMs(4.6, 5), "the driver shortened the 5 ms period: do not retry 5 ms forever");
        assertEquals(0, AudioEngine.nextRenderFloorMs(8, 10));
        FakeWasapi f = new FakeWasapi();
        f.captureKeepsUp = true;   // 只是渲染慢，没有欠载：不该由 ExclusiveWatchdog 抢先触发
        AudioEngine e = engine(f);
        e.wasapiWatchdog = true;
        e.wasapiClock = fastClock(16);
        List<Long> periods = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        start(e, IN, OUT, 128);
        long end = System.currentTimeMillis() + 8000;
        while (!e.wasapiLockouts.isLocked(false, OUT) && System.currentTimeMillis() < end) {
            var a = e.wasapiState().active();
            if (a != null && a.render() == WasapiMode.EXCLUSIVE) {
                long p = Math.round(a.periodMs());
                if (periods.isEmpty() || periods.get(periods.size() - 1) != p) periods.add(p);
            }
            Thread.sleep(5);
        }
        assertEquals(List.of(3L, 5L, 10L), List.copyOf(periods));
        assertTrue(e.wasapiLockouts.isLocked(false, OUT));
        assertFalse(new ExclusiveLockouts(lockouts()).isLocked(false, OUT), "this session only, not saved");
        waitFor(() -> e.wasapiState().active() != null && e.wasapiState().active().render() == WasapiMode.SHARED_LOW && e.isRunning());
        assertEquals(0, FallbackFake.opens.get(), "stays on WASAPI");
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** 看门狗时钟加速 k 倍（真时间 1 秒 = 看门狗 k 秒）。 */
    private static java.util.function.LongSupplier fastClock(int k) {
        long base = System.nanoTime();
        return () -> base + (System.nanoTime() - base) * k;
    }

    /**
     * 终审 I2（裁定：看门狗只在流开始后的前 15 s 评估）：玩了 20 分钟才开始的持续爆音不锁定、不写文件、不重开、不提示。
     * 时钟：第一次喂（看门狗开始计时）是真时间，之后跳到 20 分钟以后。
     */
    @Test
    void watchdogTripLateInTheSessionDoesNotWriteTheLockout() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.exclusiveCaptureFlags = dev.riffcraft.audio.io.wasapi.WasapiIds.AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY;
        AudioEngine e = engine(f);
        e.wasapiWatchdog = true;
        AtomicBoolean first = new AtomicBoolean(true);
        e.wasapiClock = () -> System.nanoTime() + (first.getAndSet(false) ? 0 : 20 * 60 * 1_000_000_000L);
        start(e);
        waitFor(() -> "OK".equals(e.status()) && e.isRunning() && !first.get());
        Thread.sleep(2500);
        assertFalse(Files.exists(lockouts()), "a late trip never persists a lock-out");
        assertTrue(e.wasapiLockouts.isEmpty());
        assertNull(e.takeWasapiUnstableNotice());
        assertEquals(1, created.get(), "no reopen");
        assertEquals(WasapiMode.EXCLUSIVE, e.wasapiState().active().capture());
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** 终审 M4：看门狗触发后重开失败、退回 OpenAL：提示按实际结果说"改用 OpenAL"，不说"共享低延迟"。 */
    @Test
    void watchdogNoticeSaysOpenAlWhenTheReopenFallsBack() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.exclusiveCaptureFlags = dev.riffcraft.audio.io.wasapi.WasapiIds.AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY;
        AudioEngine e = engine(f);
        e.wasapiWatchdog = true;
        e.wasapiClock = fastClock(8);
        f.onCreateEnumerator = () -> { if (created.get() >= 2) f.fail("createEnumerator", WasapiIds.E_NOINTERFACE); };
        start(e);
        waitFor(() -> FallbackFake.opens.get() == 1 && "OK".equals(e.status()) && e.isRunning());
        assertEquals(new AudioEngine.UnstableNotice("Microphone (Realtek)", "message.riffcraft.wasapi_unstable.openal"),
                e.takeWasapiUnstableNotice());
        assertTrue(Files.exists(lockouts()), "early trip still persists");
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** 终审 M4：没有 IAudioClient3（没有共享低延迟）：重开落到普通共享，提示也说"共享"。 */
    @Test
    void watchdogNoticeSaysSharedWhenSharedLowIsUnavailable() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.exclusiveCaptureFlags = dev.riffcraft.audio.io.wasapi.WasapiIds.AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY;
        f.client3 = false;
        AudioEngine e = engine(f);
        e.wasapiWatchdog = true;
        e.wasapiClock = fastClock(8);
        start(e);
        waitFor(() -> created.get() == 2 && "OK".equals(e.status()) && e.isRunning() && e.wasapiState().active() != null
                && e.wasapiState().active().capture() == WasapiMode.SHARED);
        assertEquals(new AudioEngine.UnstableNotice("Microphone (Realtek)", "message.riffcraft.wasapi_unstable.shared"),
                e.takeWasapiUnstableNotice());
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    /** 终审 M6：K 菜单每帧问 wasapiNeedsRetry()：不走 WASAPI 时（以及在渲染线程上）不能去创建 / 读锁定文件。 */
    @Test
    void wasapiNeedsRetryDoesNotLoadTheLockoutStore() {
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = FallbackFake::new;   // 非 WASAPI 路径
        assertFalse(e.wasapiNeedsRetry());
        assertNull(e.wasapiLockouts, "the lock-out store was created from wasapiNeedsRetry()");
    }

    /** 假的 Minecraft 声音引擎：在"客户端线程"上直接跑，记录重载次数。 */
    private static class FakeMcSound implements AudioEngine.MinecraftSound {
        final AtomicBoolean loaded;
        final AtomicInteger reloads = new AtomicInteger();
        FakeMcSound(boolean loaded) { this.loaded = new AtomicBoolean(loaded); }
        @Override public boolean loaded() { return loaded.get(); }
        @Override public void reload() { reloads.incrementAndGet(); loaded.set(true); }
        @Override public void onClientThread(Runnable r) { r.run(); }
    }

    /** Windows 实测：独占 JAM BUDDY 时用户把系统默认播放设备换成它（Minecraft 跟随默认）→ 引擎重开成共享，不锁定。 */
    @Test
    void defaultPlaybackDeviceMovingOntoTheExclusiveRenderReopensShared() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.multimediaDefaultRender = "ren-0";
        AudioEngine e = engine(f);
        e.setMinecraftOutputDevice(() -> "");
        // Minecraft 先察觉默认设备变了、在被独占的设备上重启声音失败（loaded=false），之后不会自己再试
        FakeMcSound mc = new FakeMcSound(false);
        e.setMinecraftSound(mc);
        try {
            start(e, IN, OUT, 128);
            waitFor(() -> "OK".equals(e.status()) && e.wasapiState().active() != null);
            assertEquals(WasapiMode.EXCLUSIVE, e.wasapiState().active().render());
            assertEquals(0, mc.reloads.get(), "a normal start never touches Minecraft's sound engine");
            f.multimediaDefaultRender = "ren-1";
            waitFor(() -> created.get() == 2 && "OK".equals(e.status()) && e.isRunning() && e.wasapiState().active() != null
                    && e.wasapiState().active().render() != WasapiMode.EXCLUSIVE);
            assertTrue(e.wasapiLockouts.isEmpty(), "no lockout");
            assertFalse(e.wasapiNeedsRetry());
            waitFor(() -> mc.reloads.get() == 1);
            e.stop();
            e.shutdown();
            waitFor(() -> f.totalLive() == 0);
            // 换回去：下次打开又是独占
            f.multimediaDefaultRender = "ren-0";
            start(e, IN, OUT, 128);
            waitFor(() -> created.get() == 3 && "OK".equals(e.status()) && e.isRunning() && e.wasapiState().active() != null);
            assertEquals(WasapiMode.EXCLUSIVE, e.wasapiState().active().render());
            assertEquals(1, mc.reloads.get(), "restarted exactly once");
        } finally {
            e.stop();
            e.shutdown();
        }
        waitFor(() -> f.totalLive() == 0);
    }

    @Test
    void minecraftSoundRestartOnlyAfterADefaultDeviceReopenThatEndedShared() {
        for (AudioEngine.Reopen r : AudioEngine.Reopen.values()) {
            for (WasapiMode m : WasapiMode.values()) {
                boolean expected = r == AudioEngine.Reopen.DEFAULT_DEVICE && m != WasapiMode.EXCLUSIVE;
                assertEquals(expected, AudioEngine.shouldRestartMinecraftSound(r, m), r + " / " + m);
            }
            assertFalse(AudioEngine.shouldRestartMinecraftSound(r, null), "no render mode known");
        }
    }

    @Test
    void minecraftSoundIsRestartedOnlyWhenItIsOff() {
        FakeMcSound on = new FakeMcSound(true);
        assertFalse(AudioEngine.restartMinecraftSoundIfOff(on));
        assertEquals(0, on.reloads.get(), "a working sound engine is left alone (a reload would cut every sound)");
        FakeMcSound off = new FakeMcSound(false);
        assertTrue(AudioEngine.restartMinecraftSoundIfOff(off));
        assertEquals(1, off.reloads.get());
        FakeMcSound broken = new FakeMcSound(false) {
            @Override public boolean loaded() { throw new IllegalStateException("no client"); }
        };
        assertFalse(AudioEngine.restartMinecraftSoundIfOff(broken), "errors are swallowed");
        assertEquals(0, broken.reloads.get());
    }
}
