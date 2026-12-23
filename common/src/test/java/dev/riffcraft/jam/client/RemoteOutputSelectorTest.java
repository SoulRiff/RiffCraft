package dev.riffcraft.jam.client;

import dev.riffcraft.audio.io.wasapi.FakeWasapi;
import dev.riffcraft.audio.io.wasapi.WasapiIds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** 远程混音输出的设备选择：Windows+WASAPI → WASAPI 共享，否则 OpenAL；打开失败回退；崩溃哨兵；断开后重开。 */
class RemoteOutputSelectorTest {
    @TempDir Path dir;
    private final FakeWasapi fake = new FakeWasapi();
    private final List<String> openal = new ArrayList<>();
    private boolean wasapiPath = true;
    private RemoteMixOutput out;

    private final class FakeOpenAl implements RemoteMixOutput.Device {
        @Override public String open(String name) { synchronized (openal) { openal.add("open:" + name); } return name; }
        @Override public boolean pump(RemoteMix.Bus bus) { return true; }
        @Override public void close() { synchronized (openal) { openal.add("close"); } }
    }

    private Path lock() { return dir.resolve(RemoteOutputSelector.LOCK_FILE); }

    private RemoteOutputSelector selector() {
        return new RemoteOutputSelector(() -> wasapiPath, () -> fake, this::lock, FakeOpenAl::new);
    }

    private int openalOpens() { synchronized (openal) { return (int) openal.stream().filter(e -> e.startsWith("open:")).count(); } }

    @AfterEach void tearDown() { if (out != null) out.stop(); }

    @Test void windowsWithWasapiPathGetsWasapiOtherwiseOpenAl() {
        RemoteOutputSelector sel = selector();
        assertInstanceOf(RemoteOutputSelector.WasapiDevice.class, sel.get());
        wasapiPath = false;
        assertInstanceOf(FakeOpenAl.class, sel.get(), "Mac / Linux / backend=openal: unchanged OpenAL path");
    }

    @Test void standardSelectorIsOpenAlOffWindows() {
        // 这台测试机不是 Windows（或后端不是 auto/wasapi 时）：默认构造的输出走 OpenAL，Mac/Linux 不变
        org.junit.jupiter.api.Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase().startsWith("windows"));
        RemoteOutputSelector sel = RemoteMixOutput.standardSelector();
        assertFalse(sel.get() instanceof RemoteOutputSelector.WasapiDevice);
    }

    @Test void wasapiOpensSharedAndArmsItsOwnSentinel() {
        RemoteOutputSelector sel = selector();
        RemoteMixOutput.Device d = sel.get();
        assertEquals("Speakers (Realtek)", d.open(""));
        assertTrue(Files.exists(lock()), "sentinel armed during WASAPI remote-output init");
        assertEquals(RemoteOutputSelector.WASAPI_LABEL, sel.active());
        assertTrue(d.blocking(), "event-driven: the output loop must not sleep between pumps");
        assertTrue(d.pump(new RemoteMix.Bus(RemoteMix.BLOCK_FRAMES)));
        d.close();
        assertFalse(Files.exists(lock()), "clean close disarms");
        assertEquals(0, fake.totalLive(), fake.balance());
    }

    @Test void initFailureFallsBackToOpenAlAndRemembersItForTheSession() {
        fake.fail("activate:render", 0x80070005);
        RemoteOutputSelector sel = selector();
        RemoteMixOutput.Device d = sel.get();
        assertEquals("dev", d.open("dev"), "fell back to OpenAL in the same open");
        assertEquals(1, openalOpens());
        assertFalse(d.blocking(), "OpenAL delegate: normal 2 ms pump loop");
        assertTrue(sel.fallback());
        assertTrue(sel.needsRetry());
        assertTrue(sel.fallbackReason().startsWith("activate:"), sel.fallbackReason());
        assertFalse(Files.exists(lock()), "failed init disarms");
        d.close();
        assertInstanceOf(FakeOpenAl.class, sel.get(), "no WASAPI retry this session");
        assertEquals(0, fake.totalLive(), fake.balance());
        sel.retry();
        assertInstanceOf(RemoteOutputSelector.WasapiDevice.class, sel.get(), "Retry WASAPI clears the fallback");
    }

    @Test void crashDuringInitDisablesWasapiNextLaunchAndRetryClearsIt() throws Exception {
        RemoteOutputSelector first = selector();
        first.get().open("");     // 模拟：打开（写锁）后进程在原生代码里崩溃 → 不 close，锁留着
        assertTrue(Files.exists(lock()));
        RemoteOutputSelector next = selector();   // 下次启动
        assertInstanceOf(FakeOpenAl.class, next.get());
        assertTrue(next.disabledByCrash());
        assertTrue(next.needsRetry());
        assertFalse(Files.exists(lock()), "leftover consumed");
        next.retry();
        assertFalse(next.disabledByCrash());
        assertInstanceOf(RemoteOutputSelector.WasapiDevice.class, next.get());
    }

    @Test void sentinelIsDeletedOnceHealthyFromTheMainThreadTick() {
        RemoteOutputSelector sel = selector();
        RemoteMixOutput.Device d = sel.get();
        d.open("");
        sel.tick(System.nanoTime());
        assertTrue(Files.exists(lock()), "not yet 5 s");
        sel.tick(System.nanoTime() + 6_000_000_000L);
        assertFalse(Files.exists(lock()), "healthy after 5 s");
        d.close();
    }

    @Test void disconnectReopensWasapiThroughTheOutputThread() throws Exception {
        RemoteOutputSelector sel = selector();
        out = new RemoteMixOutput(new RemoteMix.Bus(RemoteMix.BLOCK_FRAMES), sel);
        out.start("");
        waitFor(() -> fake.renderedFrames.get() > 0);
        int clientsBefore = fake.clients.size();
        fake.renderHr = WasapiIds.AUDCLNT_E_DEVICE_INVALIDATED;
        waitFor(() -> fake.live(FakeWasapi.Kind.CLIENT) == 0);   // 关掉了
        fake.renderHr = WasapiIds.S_OK;                         // 设备回来了
        long frames = fake.renderedFrames.get();
        waitFor(() -> fake.clients.size() > clientsBefore && fake.renderedFrames.get() > frames);
        assertFalse(sel.fallback(), "a disconnect is not an init failure");
        assertEquals(0, openalOpens());
        out.stop();
        waitFor(() -> fake.totalLive() == 0);
    }

    @Test void retryWasapiReopensARunningOutput() throws Exception {
        fake.fail("activate:render", 0x80070005);
        RemoteOutputSelector sel = selector();
        out = new RemoteMixOutput(new RemoteMix.Bus(RemoteMix.BLOCK_FRAMES), sel);
        out.start("");
        waitFor(() -> openalOpens() == 1);
        assertTrue(out.wasapiNeedsRetry());
        fake.clearFail("activate:render");
        out.retryWasapi();
        waitFor(() -> fake.renderedFrames.get() > 0);
        assertFalse(out.wasapiNeedsRetry());
        assertEquals(RemoteOutputSelector.WASAPI_LABEL, sel.active());
    }

    // ---- review fixes

    private static final RemoteMix.Bus BUS = new RemoteMix.Bus(RemoteMix.BLOCK_FRAMES);

    /** 打开一次 WASAPI，一直 pump 到它要求重开，再关掉。返回 pump 的次数。 */
    private static int runUntilReopen(RemoteMixOutput.Device d) {
        d.open("");
        int n = 0;
        while (d.pump(BUS) && n < 10_000) n++;
        d.close();
        return n;
    }

    @Test void persistentStallFallsBackToOpenAlAfterThreeBadReopens() {
        RemoteOutputSelector sel = selector();
        fake.waitMode = 1;   // 事件永远不来
        for (int i = 0; i < RemoteOutputSelector.MAX_BAD_REOPENS; i++) {
            RemoteMixOutput.Device d = sel.get();
            assertInstanceOf(RemoteOutputSelector.WasapiDevice.class, d, "attempt " + i);
            runUntilReopen(d);
        }
        assertTrue(sel.fallback());
        assertEquals("stalled", sel.fallbackReason());
        assertInstanceOf(FakeOpenAl.class, sel.get());
        assertEquals(0, fake.totalLive(), fake.balance());
    }

    @Test void healthyWakesResetTheBadReopenCount() {
        RemoteOutputSelector sel = selector();
        fake.waitMode = 1;
        runUntilReopen(sel.get());
        runUntilReopen(sel.get());
        assertEquals(2, sel.badReopens());
        fake.waitMode = 0;
        RemoteMixOutput.Device d = sel.get();
        d.open("");
        for (int i = 0; i < RemoteOutputSelector.HEALTHY_WAKES + 5; i++) assertTrue(d.pump(BUS));
        d.close();
        assertEquals(0, sel.badReopens());
        fake.waitMode = 1;
        runUntilReopen(sel.get());
        assertFalse(sel.fallback(), "one stall after a healthy run does not fall back");
    }

    @Test void transientFailureOnAReopenUsesOpenAlOnceThenTriesWasapiAgain() {
        RemoteOutputSelector sel = selector();
        RemoteMixOutput.Device first = sel.get();
        first.open("");
        first.close();
        fake.fail("device:render", WasapiIds.E_NOTFOUND);   // 重开时没有默认设备（刚拔掉）
        RemoteMixOutput.Device d = sel.get();
        assertInstanceOf(RemoteOutputSelector.WasapiDevice.class, d);
        assertEquals("", d.open(""));
        assertEquals(1, openalOpens(), "OpenAL this time");
        d.close();
        assertFalse(sel.fallback(), "not sticky");
        fake.clearFail("device:render");
        assertInstanceOf(RemoteOutputSelector.WasapiDevice.class, sel.get(), "next reopen tries WASAPI again");
    }

    @Test void nonTransientFailureOnAReopenIsSticky() {
        RemoteOutputSelector sel = selector();
        RemoteMixOutput.Device first = sel.get();
        first.open("");
        first.close();
        fake.fail("activate:render", 0x80070005);
        RemoteMixOutput.Device d = sel.get();
        d.open("");
        d.close();
        assertTrue(sel.fallback());
    }

    @Test void transientFailureOnTheFirstOpenIsSticky() {
        fake.fail("device:render", WasapiIds.E_NOTFOUND);
        RemoteOutputSelector sel = selector();
        RemoteMixOutput.Device d = sel.get();
        d.open("");
        d.close();
        assertTrue(sel.fallback(), "first open: WASAPI never worked this session");
    }

    @Test void apiFactoryThrowingFallsBackInsteadOfEscaping() {
        RemoteOutputSelector sel = new RemoteOutputSelector(() -> true, () -> { throw new UnsatisfiedLinkError("jna"); }, this::lock, FakeOpenAl::new);
        RemoteMixOutput.Device d = sel.get();
        assertEquals("x", d.open("x"));
        assertTrue(sel.fallback());
        assertFalse(Files.exists(lock()), "sentinel not left armed");
        d.close();
    }

    @Test void blockSizeIsPassedSoTheStreamAsksForTheEnginePeriod() {
        RemoteOutputSelector sel = new RemoteOutputSelector(() -> true, () -> fake, this::lock, FakeOpenAl::new, () -> 256);
        RemoteMixOutput.Device d = sel.get();
        d.open("");
        assertEquals(272, ((RemoteOutputSelector.WasapiDevice) d).stream().periodFrames());
        d.close();
    }

    @Test void forcedRemoteOutDeviceReachesTheWasapiStream() {
        RemoteOutputSelector sel = selector();
        sel.forcedDevice(() -> "jam buddy");
        RemoteMixOutput.Device d = sel.get();
        assertEquals("Speakers (JAM BUDDY II)", d.open(""));
        d.close();
    }

    @Test void backendModeMentionsBluetooth() {
        assertTrue(RemoteOutputSelector.backendMode("shared", 480, 1920, true)
                .endsWith("bluetooth=true (codec/radio latency not included, typically 100-200 ms)"));
        assertEquals("shared(period=480 buffer=1920)", RemoteOutputSelector.backendMode("shared", 480, 1920, false));
    }

    @Test void openAlFallbackResolvesTheForcedDeviceToAnAlName() {
        List<String> wasapi = List.of("Speakers (Realtek)", "Headphones (WH-1000XM5)");
        List<String> al = List.of("OpenAL Soft on Speakers (Realtek)", "OpenAL Soft on Headphones (WH-1000XM5)");
        assertEquals("OpenAL Soft on Headphones (WH-1000XM5)", RemoteOutHook.openAlName("#1", wasapi, al));
        assertEquals("OpenAL Soft on Speakers (Realtek)", RemoteOutHook.openAlName("realtek", List.of(), al));
        assertNull(RemoteOutHook.openAlName("#5", wasapi, al));
        assertNull(RemoteOutHook.openAlName(null, wasapi, al));
    }

    @Test void remoteOutHookIsInertWhenUnset() {
        assertNull(dev.riffcraft.test.TestConfig.parse(k -> null).remoteOut());
        assertNull(dev.riffcraft.test.TestConfig.parse(k -> k.equals("remoteOut") ? "  " : null).remoteOut());
        assertEquals("#2", dev.riffcraft.test.TestConfig.parse(k -> k.equals("remoteOut") ? " #2 " : null).remoteOut());
        assertNull(RemoteOutHook.spec(), "no -Driffcraft.test.* in the unit-test JVM");
    }

    /** 吉他引擎独占着设备时远程混音打开得到 DEVICE_IN_USE：每秒重试，不退回 OpenAL、不长退避；设备一放开几秒内就跟上。 */
    @Test void deviceInUseRetriesSoonAndFollowsOnceReleased() throws Exception {
        fake.fail("initialize:render:shared-low", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        fake.fail("initialize:render:shared", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        RemoteOutputSelector sel = selector();
        out = new RemoteMixOutput(new RemoteMix.Bus(RemoteMix.BLOCK_FRAMES), sel);
        out.start("");
        Thread.sleep(2500);
        assertEquals(0, openalOpens(), "no OpenAL: it would fail on the same exclusively held device and back off");
        assertFalse(sel.fallback());
        assertTrue(fake.clients.size() >= 3, "retried about every second: " + fake.clients.size());
        assertEquals(OutputStatus.State.WAITING, out.status().state(), "the K menu says it is waiting for the device");
        long t0 = System.nanoTime();
        fake.clearFail("initialize:render:shared-low");
        fake.clearFail("initialize:render:shared");
        waitFor(() -> fake.renderedFrames.get() > 0);
        assertTrue(System.nanoTime() - t0 < 2_500_000_000L, "followed within a couple of seconds");
        assertEquals(0, openalOpens());
    }

    @Test void deviceInUseForeverEventuallyUsesTheNormalFallback() {
        fake.fail("initialize:render:shared-low", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        fake.fail("initialize:render:shared", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        RemoteOutputSelector sel = selector();
        int retries = 0;
        for (int i = 0; i < RemoteOutputSelector.MAX_IN_USE_RETRIES + 1; i++) {
            RemoteMixOutput.Device d = sel.get();
            try {
                d.open("");
                break;
            } catch (RemoteMixOutput.RetrySoonException e) {
                retries++;
            } finally {
                d.close();
            }
        }
        assertEquals(RemoteOutputSelector.MAX_IN_USE_RETRIES, retries);
        assertEquals(1, openalOpens(), "after the cap: the normal path (OpenAL)");
    }

    /** 一次打开：RetrySoon → "retry"，打开成功 → "ok"（关掉），走了 OpenAL → "openal"。 */
    private static String openOnce(RemoteOutputSelector sel) {
        RemoteMixOutput.Device d = sel.get();
        try {
            d.open("");
            return sel.active().equals(RemoteOutputSelector.WASAPI_LABEL) ? "ok" : "openal";
        } catch (RemoteMixOutput.RetrySoonException e) {
            return "retry";
        } finally {
            d.close();
        }
    }

    private static int retriesUntilSomethingElse(RemoteOutputSelector sel) {
        int n = 0;
        while (n <= RemoteOutputSelector.MAX_IN_USE_RETRIES && "retry".equals(openOnce(sel))) n++;
        return n;
    }

    @Test void retryButtonGivesTheInUseRetriesAFreshStart() {
        fake.fail("initialize:render:shared-low", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        fake.fail("initialize:render:shared", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        RemoteOutputSelector sel = selector();
        assertEquals(RemoteOutputSelector.MAX_IN_USE_RETRIES, retriesUntilSomethingElse(sel), "cap reached, then OpenAL");
        sel.retry();
        assertEquals("retry", openOnce(sel), "after 'Retry WASAPI' the in-use retries start over");
        assertEquals(RemoteOutputSelector.MAX_IN_USE_RETRIES - 1, retriesUntilSomethingElse(sel));
        sel.retry();
        for (int i = 0; i < 10; i++) assertEquals("retry", openOnce(sel));
        sel.retry();   // 中途按"重试 WASAPI"：也是从头算
        assertEquals(RemoteOutputSelector.MAX_IN_USE_RETRIES, retriesUntilSomethingElse(sel));
    }

    @Test void aSuccessResetsTheInUseRetries() {
        fake.fail("initialize:render:shared-low", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        fake.fail("initialize:render:shared", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        RemoteOutputSelector sel = selector();
        for (int i = 0; i < RemoteOutputSelector.MAX_IN_USE_RETRIES - 1; i++) assertEquals("retry", openOnce(sel));
        fake.clearFail("initialize:render:shared-low");
        fake.clearFail("initialize:render:shared");
        assertEquals("ok", openOnce(sel));
        fake.fail("initialize:render:shared-low", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        fake.fail("initialize:render:shared", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        assertEquals(RemoteOutputSelector.MAX_IN_USE_RETRIES, retriesUntilSomethingElse(sel), "a full set of retries again");
    }

    @Test void eachInUseEpisodeAfterTheCapGetsItsOwnRetries() {
        RemoteOutputSelector sel = selector();
        assertEquals("ok", openOnce(sel));   // 开过一次：之后的失败按"重开"处理（OpenAL 只用这一次，不粘住）
        fake.fail("initialize:render:shared-low", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        fake.fail("initialize:render:shared", WasapiIds.AUDCLNT_E_DEVICE_IN_USE);
        assertEquals(RemoteOutputSelector.MAX_IN_USE_RETRIES, retriesUntilSomethingElse(sel), "first episode, then OpenAL once");
        assertFalse(sel.fallback(), "a reopen failure is not sticky");
        assertEquals(RemoteOutputSelector.MAX_IN_USE_RETRIES, retriesUntilSomethingElse(sel), "next episode: a full set again");
    }

    private static void waitFor(BooleanSupplier c) throws InterruptedException {
        long end = System.nanoTime() + 5_000_000_000L;
        while (!c.getAsBoolean()) {
            assertTrue(System.nanoTime() < end, "timed out");
            Thread.sleep(5);
        }
    }
}
