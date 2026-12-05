package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.wasapi.FakeWasapi.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;
import static org.junit.jupiter.api.Assertions.*;

/** WasapiBackend 的控制逻辑（假绑定层）：获取/释放成对、模式回退与原因、独占重试、暂停/恢复、join 超时、故障语义。 */
class WasapiLifecycleTest {
    private static final String AUDIO_THREAD = WasapiBackend.THREAD_NAME;

    private static WasapiBackend backend(FakeWasapi f) {
        return new WasapiBackend(f, 2000, 500);
    }

    private static void assertBalanced(FakeWasapi f) {
        assertEquals(0, f.totalLive(), "unbalanced: " + f.balance());
    }

    private static void waitFor(java.util.function.BooleanSupplier c) throws Exception {
        long end = System.currentTimeMillis() + 3000;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) fail("timed out");
            Thread.sleep(2);
        }
    }

    @Test
    void exclusiveOpenRunCloseIsBalancedAndReleasedOnTheAudioThread() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("JAM BUDDY II", "JAM BUDDY II", 128, 0, true);
        assertEquals(WasapiMode.EXCLUSIVE, b.mode());
        assertEquals("Microphone (JAM BUDDY II)", b.inputName());
        assertEquals("Speakers (JAM BUDDY II)", b.outputName());
        assertEquals(48000, (int) b.sampleRate());
        assertEquals(WasapiFormat.Kind.INT24_IN_32, b.captureFormat().kind());
        assertTrue(b.describe().contains("mode=exclusive"), b.describe());
        // 独占：周期 = max(最小周期 3 ms = 144 帧, 128) = 144
        assertEquals(144, b.periodFrames());
        b.start((buf, n, g) -> { g[0] = g[1] = 1f; });
        int w0 = f.waits.get();
        waitFor(() -> f.waits.get() > w0 + 5);
        assertEquals(WasapiBackend.Health.OK, b.health());
        assertTrue(f.calls.contains("mmcssEnter:Pro Audio"));
        assertTrue(f.calls.stream().anyMatch(s -> s.startsWith("Prefill:")), "render prefilled with silence");
        b.close();
        assertFalse(b.joinTimedOut());
        assertBalanced(f);
        for (Kind k : Kind.values()) {
            if (k == Kind.ENUMERATOR) continue; // 枚举器同样在音频线程上
            for (String t : f.releaseThreads.get(k)) assertEquals(AUDIO_THREAD, t, k + " released on " + t);
        }
        assertEquals(f.coInitThread, f.coUninitThread);
        // 顺序：Stop（两侧）在任何 Release 之前；CloseHandle 在 Release 之后；MMCSS 最后（同一线程）
        List<String> c = new ArrayList<>(f.calls);
        int lastStop = Math.max(c.lastIndexOf("Stop:capture"), c.lastIndexOf("Stop:render"));
        int firstRel = indexOfPrefix(c, "Release:");
        assertTrue(lastStop >= 0 && lastStop < firstRel, c.toString());
        assertTrue(c.lastIndexOf("Release:client:render") < c.indexOf("CloseHandle"), c.toString());
        assertEquals("mmcssLeave", c.get(c.size() - 1));
    }

    private static int indexOfPrefix(List<String> c, String p) {
        for (int i = 0; i < c.size(); i++) if (c.get(i).startsWith(p)) return i;
        return -1;
    }

    /** 每个故障点：独占失败后要么回退成功、要么整体失败——无论哪种，关闭后都成对释放。 */
    @ParameterizedTest
    @ValueSource(strings = {"createEnumerator", "enumerate:capture", "enumerate:render", "device:capture", "device:render",
            "activate:capture", "activate:render", "mixFormat:capture", "mixFormat:render", "devicePeriod:capture",
            "initialize:capture:exclusive", "initialize:render:exclusive", "bufferSize:capture", "bufferSize:render",
            "getService:capture", "getService:render", "setEvent:capture", "setEvent:render", "start:capture", "start:render",
            "createEvent", "enginePeriod:render", "initialize:render:shared-low", "initialize:capture:shared"})
    void everyFailurePointReleasesEverything(String point) throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.fail(point, AUDCLNT_E_DEVICE_IN_USE);
        WasapiBackend b = backend(f);
        try {
            b.open("", "", 128, 0, true);
            b.start((buf, n, g) -> {});
        } catch (WasapiBackend.WasapiException e) {
            assertNotNull(e.getMessage());
        } finally {
            b.close();
        }
        assertBalanced(f);
    }

    @Test
    void allModesFailingThrowsWithChainSummaryAndReleases() {
        FakeWasapi f = new FakeWasapi();
        f.fail("activate:capture", AUDCLNT_E_DEVICE_INVALIDATED);
        WasapiBackend b = backend(f);
        WasapiBackend.WasapiException e = assertThrows(WasapiBackend.WasapiException.class, () -> b.open("", "", 128, 0, true));
        assertTrue(e.getMessage().contains("exclusive"), e.getMessage());
        assertTrue(e.getMessage().contains("AUDCLNT_E_DEVICE_INVALIDATED"), e.getMessage());
        b.close();
        assertBalanced(f);
    }

    @Test
    void captureCannotDoExclusiveDropsBothSidesToSharedLowWithReason() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.fail("initialize:capture:exclusive", AUDCLNT_E_DEVICE_IN_USE);
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        assertEquals(WasapiMode.SHARED_LOW, b.mode());
        String r = b.chain().reason(WasapiMode.EXCLUSIVE);
        assertTrue(r.contains("capture") && r.contains("AUDCLNT_E_DEVICE_IN_USE"), r);
        // 两侧都用共享低延迟；周期 = 128（≥ min 128，按 fundamental 48 取整）
        assertEquals("shared-low", f.lastClient("capture").initMode);
        assertEquals("shared-low", f.lastClient("render").initMode);
        assertEquals(128, f.lastClient("render").sharedLowFrames);
        b.close();
        assertBalanced(f);
    }

    @Test
    void fallbackOrderExclusiveThenSharedLowThenShared() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.exclusiveKinds = java.util.EnumSet.noneOf(WasapiFormat.Kind.class);
        f.client3 = false;
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        assertEquals(WasapiMode.SHARED, b.mode());
        assertTrue(b.chain().reason(WasapiMode.EXCLUSIVE).contains("format"), b.chain().summary());
        assertTrue(b.chain().reason(WasapiMode.SHARED_LOW).contains("IAudioClient3"), b.chain().summary());
        assertEquals("shared", f.lastClient("render").initMode);
        assertEquals(0L, f.lastClient("render").periodHns);
        b.close();
        assertBalanced(f);
    }

    @Test
    void exclusiveDisabledByUserStartsAtSharedLow() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, false);
        assertEquals(WasapiMode.SHARED_LOW, b.mode());
        assertEquals("disabled by user setting", b.chain().reason(WasapiMode.EXCLUSIVE));
        assertTrue(f.calls.stream().noneMatch(s -> s.contains(":exclusive:")));
        b.close();
        assertBalanced(f);
    }

    @Test
    void sharedLowWithDifferentMixRatesFallsBackToSharedWithAutoConvert() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.captureMix = FakeWasapi.mix(44100, 2);
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, false);
        assertEquals(WasapiMode.SHARED, b.mode());
        assertTrue(b.chain().reason(WasapiMode.SHARED_LOW).contains("rate"), b.chain().summary());
        FakeWasapi.FakeClient r = f.lastClient("render");
        assertEquals(44100, MixFormat.parse(r.format).rate());
        assertNotEquals(0, r.flags & WasapiBackend.AUTOCONVERT_FLAGS);
        b.close();
        assertBalanced(f);
    }

    @Test
    void exclusiveBufferNotAlignedRetriesWithAlignedFramesOnAFreshClient() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.alignedFrames = 160;
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        assertEquals(WasapiMode.EXCLUSIVE, b.mode());
        assertEquals(160, b.periodFrames());
        // 每侧：第一个客户端被释放，第二个用 hns = round(160 * 1e7 / 48000) = 33333 初始化
        assertTrue(f.client("capture", 0).rel);
        assertEquals(33333L, f.client("capture", 1).periodHns);
        assertEquals(33333L, f.client("capture", 1).bufferHns);
        assertEquals(33333L, f.client("render", 1).periodHns);
        b.close();
        assertBalanced(f);
    }

    @Test
    void parkingExclusiveReleasesTheDeviceAndResumeReopens() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        b.start((buf, n, g) -> {});
        assertTrue(b.pause());
        // 独占暂停：设备、客户端全部释放（其他程序能用这块声卡），只剩 COM / MMCSS 和线程
        assertEquals(0, f.live(Kind.CLIENT), f.balance());
        assertEquals(0, f.live(Kind.DEVICE), f.balance());
        assertEquals(0, f.live(Kind.CAPTURE) + f.live(Kind.RENDER) + f.live(Kind.EVENT), f.balance());
        assertEquals(1, f.live(Kind.COM));
        b.resume();
        assertEquals(WasapiMode.EXCLUSIVE, b.mode());
        assertEquals(2, f.live(Kind.CLIENT));
        int w0 = f.waits.get();
        waitFor(() -> f.waits.get() > w0 + 3);
        b.close();
        assertBalanced(f);
    }

    @Test
    void parkingSharedStopsButKeepsStreamsAndResumeResetsAndStarts() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, false);
        b.start((buf, n, g) -> {});
        assertTrue(b.pause());
        assertEquals(2, f.live(Kind.CLIENT));
        assertFalse(f.lastClient("render").started);
        b.resume();
        assertTrue(f.calls.contains("Reset:render"));
        assertTrue(f.lastClient("render").started);
        assertEquals(2, f.acquired.get(Kind.CLIENT).get(), "no re-activation for shared resume");
        b.close();
        assertBalanced(f);
    }

    @Test
    void joinTimeoutLeavesObjectsUnreleasedThenTheAudioThreadCleansUpItself() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = new WasapiBackend(f, 2000, 100);
        b.open("", "", 128, 0, true);
        f.waitMode = 2; // 音频线程卡在 WaitForSingleObject 里（驱动卡死）
        b.start((buf, n, g) -> {});
        int w0 = f.waits.get();
        waitFor(() -> f.waits.get() > w0);
        Thread.sleep(20);
        b.close();
        assertTrue(b.joinTimedOut());
        assertEquals(2, f.live(Kind.CLIENT), "nothing released from the closing thread");
        f.unblock.countDown();
        waitFor(() -> f.totalLive() == 0);
        assertTrue(f.releaseThreads.get(Kind.CLIENT).stream().allMatch(AUDIO_THREAD::equals));
    }

    @Test
    void deviceInvalidatedMeansDisconnected() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        b.start((buf, n, g) -> {});
        f.renderHr = AUDCLNT_E_DEVICE_INVALIDATED;
        waitFor(() -> b.health() != WasapiBackend.Health.OK);
        assertEquals(WasapiBackend.Health.DISCONNECTED, b.health());
        assertFalse(b.pause(), "a failed stream is not parked");
        b.close();
        assertBalanced(f);
    }

    @Test
    void captureInvalidatedMeansDisconnectedToo() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        b.start((buf, n, g) -> {});
        f.captureHr = AUDCLNT_E_DEVICE_INVALIDATED;
        waitFor(() -> b.health() != WasapiBackend.Health.OK);
        assertEquals(WasapiBackend.Health.DISCONNECTED, b.health());
        b.close();
        assertBalanced(f);
    }

    @Test
    void eventTimeoutMeansStalled() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        f.waitMode = 1;
        b.start((buf, n, g) -> {});
        waitFor(() -> b.health() != WasapiBackend.Health.OK);
        assertEquals(WasapiBackend.Health.STALLED, b.health());
        b.close();
        assertBalanced(f);
    }

    @Test
    void comChangedModeMovesToAFreshThreadAndDoesNotUninitializeTheFirst() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.changedModeOnce = true;
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        assertEquals(2, f.coInitThreads.size());
        assertNotEquals(f.coInitThreads.get(0), f.coInitThreads.get(1));
        b.close();
        assertBalanced(f); // 只有成功的那次 CoInitialize 被配对
        assertEquals(1, f.released.get(Kind.COM).get());
    }

    @Test
    void mmcssFailureIsNotFatal() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.mmcssWorks = false;
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        b.start((buf, n, g) -> {});
        int w0 = f.waits.get();
        waitFor(() -> f.waits.get() > w0 + 3);
        assertEquals(WasapiBackend.Health.OK, b.health());
        b.close();
        assertBalanced(f);
    }

    @Test
    void unknownDeviceNameFallsBackToDefaultWithWarning() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("Nope", "", 128, 0, true);
        assertEquals("Microphone (Realtek)", b.inputName());
        assertTrue(b.warning().startsWith("gui.riffcraft.input_fallback|Nope|"), b.warning());
        b.close();
        assertBalanced(f);
    }

    @Test
    void openAlStyleNamesResolve() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("OpenAL Soft on Microphone (JAM BUDDY II)", "OpenAL Soft on Speakers (JAM BUDDY II)", 128, 0, true);
        assertEquals("Microphone (JAM BUDDY II)", b.inputName());
        assertEquals("Speakers (JAM BUDDY II)", b.outputName());
        assertEquals("", b.warning());
        b.close();
    }

    @Test
    void listDevicesRunsOnAWorkerThreadAndReleases() throws Exception {
        FakeWasapi f = new FakeWasapi();
        List<String> in = WasapiBackend.listDevices(f, true);
        assertEquals(List.of("Microphone (Realtek)", "Microphone (JAM BUDDY II)"), in);
        assertNotEquals(Thread.currentThread().getName(), f.coInitThread);
        assertBalanced(f);
    }

    @Test
    void latencyCombinesPlanStreamLatencyAndBacklog() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open("", "", 128, 0, true);
        var l = b.latency();
        // 输入：周期 3 ms + 流延迟 1 ms；处理块 3 ms；设备：缓冲 3 ms + 流延迟 1 ms
        assertEquals(4.0, l.inputMs(), 0.01);
        assertEquals(3.0, l.blockMs(), 0.01);
        assertEquals(4.0, l.deviceMs(), 0.01);
        b.close();
    }
}
