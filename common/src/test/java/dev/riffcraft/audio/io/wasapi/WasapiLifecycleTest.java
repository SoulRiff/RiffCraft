package dev.riffcraft.audio.io.wasapi;

import dev.riffcraft.audio.io.wasapi.FakeWasapi.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;
import static org.junit.jupiter.api.Assertions.*;

/** WasapiBackend 的控制逻辑（假绑定层）：获取/释放成对、每侧模式回退与原因、独占重试、暂停/恢复、join 超时、故障语义。 */
class WasapiLifecycleTest {
    private static final String AUDIO_THREAD = WasapiBackend.THREAD_NAME;
    /** 明确选了 JAM BUDDY（不是系统默认、不是 Minecraft 用的那个）：两侧都允许独占。 */
    private static final String IN = "Microphone (JAM BUDDY II)", OUT = "Speakers (JAM BUDDY II)";

    private static WasapiBackend backend(FakeWasapi f) {
        return new WasapiBackend(f, 2000, 500);
    }

    private static WasapiBackend.Options opts(String in, String out, boolean exclusive, String mc) {
        return new WasapiBackend.Options(in, out, 128, 0, exclusive, mc, false);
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
        b.open(IN, OUT, 128, 0, true);
        assertEquals(WasapiMode.EXCLUSIVE, b.captureMode());
        assertEquals(WasapiMode.EXCLUSIVE, b.renderMode());
        assertEquals("Microphone (JAM BUDDY II)", b.inputName());
        assertEquals("Speakers (JAM BUDDY II)", b.outputName());
        assertEquals(48000, (int) b.sampleRate());
        assertEquals(WasapiFormat.Kind.INT24_IN_32, b.captureFormat().kind());
        assertTrue(b.describe().contains("capture=exclusive") && b.describe().contains("render=exclusive"), b.describe());
        assertEquals(144, b.periodFrames());   // max(最小周期 3 ms = 144 帧, 128)
        b.start((buf, n, g) -> { g[0] = g[1] = 1f; });
        int w0 = f.waits.get();
        waitFor(() -> f.waits.get() > w0 + 5);
        assertEquals(WasapiBackend.Health.OK, b.health());
        assertTrue(f.calls.contains("mmcssEnter:Pro Audio"));
        assertTrue(f.calls.stream().anyMatch(s -> s.startsWith("Prefill:")), "render prefilled with silence");
        b.close();
        assertFalse(b.joinTimedOut());
        assertBalanced(f);
        for (Kind k : Kind.values())
            for (String t : f.releaseThreads.get(k)) assertEquals(AUDIO_THREAD, t, k + " released on " + t);
        assertEquals(f.coInitThread, f.coUninitThread);
        List<String> c = new ArrayList<>(f.calls);
        int lastStop = Math.max(c.lastIndexOf("Stop:capture"), c.lastIndexOf("Stop:render"));
        int firstRel = indexOfPrefix(c, "Release:capture");
        assertTrue(lastStop >= 0 && lastStop < firstRel, c.toString());
        assertTrue(c.lastIndexOf("Release:client:render") < c.lastIndexOf("CloseHandle"), c.toString());
        assertEquals("mmcssLeave", c.get(c.size() - 1));
    }

    private static int indexOfPrefix(List<String> c, String p) {
        for (int i = 0; i < c.size(); i++) if (c.get(i).startsWith(p)) return i;
        return -1;
    }

    /** C1：循环同时等采集、渲染两个事件，采集事件来了就读。 */
    @Test
    void loopWaitsOnBothEventsAndDrainsCaptureOnItsOwnEvent() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        b.start((buf, n, g) -> {});
        waitFor(() -> f.captureEventWakes.get() > 5);
        assertEquals(f.lastClient("capture").event, f.waitedH0);
        assertEquals(f.lastClient("render").event, f.waitedH1);
        assertNotEquals(0L, f.waitedH0);
        b.close();
        assertBalanced(f);
    }

    /** C1：两侧都独占时先试共同周期 max(采集最小, 渲染最小, 块)。 */
    @Test
    void bothExclusiveUseACommonPeriod() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.minPeriodHns = 30000;          // 采集 144 帧
        f.renderMinPeriodHns = 20000;    // 渲染 96 帧
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        assertEquals(144, b.periodFrames());
        assertEquals(144, b.capturePeriodFrames());
        b.close();
        assertBalanced(f);
    }

    @ParameterizedTest
    @ValueSource(strings = {"createEnumerator", "enumerate:capture", "enumerate:render", "device:capture", "device:render",
            "activate:capture", "activate:render", "mixFormat:capture", "mixFormat:render", "devicePeriod:capture",
            "isFormatSupported:render", "initialize:capture:exclusive", "initialize:render:exclusive", "bufferSize:capture",
            "bufferSize:render", "getService:capture", "getService:render", "setEvent:capture", "setEvent:render",
            "start:capture", "start:render", "createEvent", "enginePeriod:render", "initialize:render:shared-low",
            "initialize:capture:shared"})
    void everyFailurePointReleasesEverything(String point) throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.fail(point, AUDCLNT_E_DEVICE_IN_USE);
        WasapiBackend b = backend(f);
        try {
            b.open(IN, OUT, 128, 0, true);
            b.start((buf, n, g) -> {});
        } catch (WasapiBackend.WasapiException e) {
            assertNotNull(e.getMessage());
            assertFalse(e.hang());
        } finally {
            b.close();
        }
        assertBalanced(f);
    }

    @Test
    void allModesFailingThrowsWithReasonsAndReleases() {
        FakeWasapi f = new FakeWasapi();
        f.fail("initialize:capture:exclusive", AUDCLNT_E_DEVICE_INVALIDATED);
        f.fail("initialize:capture:shared-low", AUDCLNT_E_DEVICE_INVALIDATED);
        f.fail("initialize:capture:shared", AUDCLNT_E_DEVICE_INVALIDATED);
        WasapiBackend b = backend(f);
        WasapiBackend.WasapiException e = assertThrows(WasapiBackend.WasapiException.class, () -> b.open(IN, OUT, 128, 0, true));
        assertTrue(e.getMessage().contains("exclusive"), e.getMessage());
        assertTrue(e.getMessage().contains("AUDCLNT_E_DEVICE_INVALIDATED"), e.getMessage());
        b.close();
        assertBalanced(f);
    }

    /** I1：每侧独立：采集不能独占只让采集降级，渲染照样独占。 */
    @Test
    void captureCannotDoExclusiveOnlyCaptureDrops() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.fail("initialize:capture:exclusive", AUDCLNT_E_DEVICE_IN_USE);
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        assertEquals(WasapiMode.SHARED_LOW, b.captureMode());
        assertEquals(WasapiMode.EXCLUSIVE, b.renderMode());
        String r = b.captureChain().reason(WasapiMode.EXCLUSIVE);
        assertTrue(r.contains("AUDCLNT_E_DEVICE_IN_USE"), r);
        assertEquals(b.captureFormat().rate(), b.renderFormat().rate());
        b.close();
        assertBalanced(f);
    }

    /** M4：IsFormatSupported 说设备被占用 / 不允许独占时，原因里保留真正的 HRESULT。 */
    @Test
    void exclusiveFormatProbeKeepsTheRealReason() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.fail("isFormatSupported:capture", AUDCLNT_E_EXCLUSIVE_MODE_NOT_ALLOWED);
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        String r = b.captureChain().reason(WasapiMode.EXCLUSIVE);
        assertTrue(r.contains("AUDCLNT_E_EXCLUSIVE_MODE_NOT_ALLOWED"), r);
        b.close();
        assertBalanced(f);
    }

    @Test
    void fallbackOrderExclusiveThenSharedLowThenShared() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.exclusiveKinds = java.util.EnumSet.noneOf(WasapiFormat.Kind.class);
        f.client3 = false;
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        assertEquals(WasapiMode.SHARED, b.renderMode());
        assertEquals(WasapiMode.SHARED, b.captureMode());
        assertTrue(b.renderChain().reason(WasapiMode.EXCLUSIVE).contains("format"), b.modeSummary());
        assertTrue(b.renderChain().reason(WasapiMode.SHARED_LOW).contains("IAudioClient3"), b.modeSummary());
        assertEquals("shared", f.lastClient("render").initMode);
        assertEquals(0L, f.lastClient("render").periodHns);
        b.close();
        assertBalanced(f);
    }

    @Test
    void exclusiveDisabledByUserStartsAtSharedLow() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, false);
        assertEquals(WasapiMode.SHARED_LOW, b.renderMode());
        assertEquals(WasapiMode.SHARED_LOW, b.captureMode());
        assertEquals("disabled by user setting", b.renderChain().reason(WasapiMode.EXCLUSIVE));
        assertTrue(f.calls.stream().noneMatch(s -> s.contains(":exclusive:")));
        b.close();
        assertBalanced(f);
    }

    /** I1：默认输出（Minecraft 也可能在用）→ 渲染不独占。 */
    @Test
    void defaultOutputIsNeverExclusive() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(opts(IN, "", true, ""));
        assertEquals(WasapiMode.SHARED_LOW, b.renderMode());
        assertTrue(b.renderChain().reason(WasapiMode.EXCLUSIVE).contains("default"), b.modeSummary());
        assertEquals(WasapiMode.EXCLUSIVE, b.captureMode());
        b.close();
        assertBalanced(f);
    }

    /** I1：明确选的输出正好是 Minecraft 正在用的设备 → 不独占。 */
    @Test
    void outputSameAsMinecraftDeviceIsNotExclusive() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(opts(IN, OUT, true, "OpenAL Soft on Speakers (JAM BUDDY II)"));
        assertNotEquals(WasapiMode.EXCLUSIVE, b.renderMode());
        assertTrue(b.renderChain().reason(WasapiMode.EXCLUSIVE).contains("Minecraft"), b.modeSummary());
        b.close();
        // Minecraft 用系统默认，而明确选的输出就是系统默认设备 → 同一个设备，也不独占
        FakeWasapi g = new FakeWasapi();
        WasapiBackend c = backend(g);
        c.open(opts(IN, "Speakers (Realtek)", true, ""));
        assertNotEquals(WasapiMode.EXCLUSIVE, c.renderMode());
        c.close();
        assertBalanced(f);
        assertBalanced(g);
    }

    /** Task 3 复查 #1：Minecraft 的设备名在 WASAPI 里找不到（它实际退回系统默认）→ 按默认设备比较，选默认设备不独占。 */
    @Test
    void unresolvableMinecraftDeviceIsTreatedAsTheSystemDefault() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(opts(IN, "Speakers (Realtek)", true, "OpenAL Soft on Some Unplugged Device"));
        assertNotEquals(WasapiMode.EXCLUSIVE, b.renderMode(), b.modeSummary());
        assertTrue(b.renderChain().reason(WasapiMode.EXCLUSIVE).contains("Minecraft"), b.modeSummary());
        b.close();
        // 选的不是默认设备：照样可以独占
        FakeWasapi g = new FakeWasapi();
        WasapiBackend c = backend(g);
        c.open(opts(IN, OUT, true, "OpenAL Soft on Some Unplugged Device"));
        assertEquals(WasapiMode.EXCLUSIVE, c.renderMode(), c.modeSummary());
        c.close();
        assertBalanced(f);
        assertBalanced(g);
    }

    /** 终审 #3：OpenAL Soft 跟随 eMultimedia 默认设备：与系统默认比较时用 eMultimedia，不用 eConsole。 */
    @Test
    void systemDefaultComparisonUsesTheMultimediaRole() throws Exception {
        // eConsole 默认是 Realtek，eMultimedia 默认是 JAM BUDDY；Minecraft 跟随默认 → 它实际在 JAM BUDDY 上
        FakeWasapi f = new FakeWasapi();
        f.multimediaDefaultRender = "ren-1";
        WasapiBackend b = backend(f);
        b.open(opts(IN, OUT, true, ""));
        assertNotEquals(WasapiMode.EXCLUSIVE, b.renderMode(), b.modeSummary());
        assertTrue(b.renderChain().reason(WasapiMode.EXCLUSIVE).contains("Minecraft"), b.modeSummary());
        assertTrue(f.defaultRoles.contains(E_MULTIMEDIA), "roles used: " + f.defaultRoles);
        b.close();
        assertBalanced(f);
        // 反过来：eConsole 是 JAM BUDDY、eMultimedia 是 Realtek → 游戏不在接口上，允许独占
        FakeWasapi g = new FakeWasapi();
        g.renderDevices.set(0, new MMDeviceEnumerator.DeviceInfo("ren-0", OUT));
        g.renderDevices.set(1, new MMDeviceEnumerator.DeviceInfo("ren-1", "Speakers (Realtek)"));
        g.multimediaDefaultRender = "ren-1";
        WasapiBackend c = backend(g);
        c.open(opts(IN, OUT, true, ""));
        assertEquals(WasapiMode.EXCLUSIVE, c.renderMode(), c.modeSummary());
        c.close();
        assertBalanced(g);
    }

    /** I1：明确选、且不是 Minecraft 用的那个 → 允许独占。 */
    @Test
    void distinctExplicitOutputMayBeExclusive() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(opts(IN, OUT, true, "OpenAL Soft on Speakers (Realtek)"));
        assertEquals(WasapiMode.EXCLUSIVE, b.renderMode());
        b.close();
        assertBalanced(f);
    }

    /** I1：采集独占 + 渲染共享低延迟：采集按渲染的混音采样率协商，两侧采样率一致。 */
    @Test
    void captureExclusiveFollowsTheSharedRenderRate() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.renderMix = FakeWasapi.mix(44100, 2);
        f.exclusiveRates = java.util.Set.of(44100, 48000);
        WasapiBackend b = backend(f);
        b.open(opts(IN, "", true, ""));
        assertEquals(WasapiMode.EXCLUSIVE, b.captureMode());
        assertEquals(WasapiMode.SHARED_LOW, b.renderMode());
        assertEquals(44100, b.captureFormat().rate());
        assertEquals(44100, b.renderFormat().rate());
        b.start((buf, n, g) -> {});
        int w0 = f.waits.get();
        waitFor(() -> f.waits.get() > w0 + 6);
        assertEquals(WasapiBackend.Health.OK, b.health());
        b.close();
        assertBalanced(f);
    }

    /** M3：两侧都能独占时联合协商采样率：渲染 48k/44.1k 都行、采集只能 44.1k → 两侧独占 44.1k。 */
    @Test
    void bothExclusiveNegotiateACommonRate() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.captureMix = FakeWasapi.mix(44100, 2);
        f.exclusiveRates = java.util.Set.of(44100, 48000);
        f.captureExclusiveRates = java.util.Set.of(44100);
        WasapiBackend b = backend(f);
        b.open(opts(IN, OUT, true, "OpenAL Soft on Speakers (Realtek)"));
        assertEquals(WasapiMode.EXCLUSIVE, b.renderMode(), b.modeSummary());
        assertEquals(WasapiMode.EXCLUSIVE, b.captureMode(), b.modeSummary());
        assertEquals(44100, b.renderFormat().rate());
        assertEquals(44100, b.captureFormat().rate());
        b.close();
        assertBalanced(f);
    }

    /** 没有共同采样率：渲染照样独占（自己的首选），采集的原因写明渲染跑在多少 Hz。 */
    @Test
    void noCommonExclusiveRateKeepsRenderExclusiveAndExplains() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.captureMix = FakeWasapi.mix(44100, 2);
        f.exclusiveRates = java.util.Set.of(48000);
        f.captureExclusiveRates = java.util.Set.of(44100);
        WasapiBackend b = backend(f);
        b.open(opts(IN, OUT, true, "OpenAL Soft on Speakers (Realtek)"));
        assertEquals(WasapiMode.EXCLUSIVE, b.renderMode());
        assertEquals(48000, b.renderFormat().rate());
        assertNotEquals(WasapiMode.EXCLUSIVE, b.captureMode());
        String why = b.captureChain().reason(WasapiMode.EXCLUSIVE);
        assertTrue(why.contains("render runs exclusive at 48000 Hz"), why);
        b.close();
        assertBalanced(f);
    }

    /** 渲染共享时采集独占仍然只能跟渲染采样率；原因里写明渲染的模式和采样率。 */
    @Test
    void sharedRenderCaptureExclusiveReasonNamesTheRenderRate() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.captureMix = FakeWasapi.mix(44100, 2);
        f.exclusiveRates = java.util.Set.of(44100);
        WasapiBackend b = backend(f);
        b.open(opts(IN, "", true, ""));
        assertEquals(WasapiMode.SHARED_LOW, b.renderMode());
        String why = b.captureChain().reason(WasapiMode.EXCLUSIVE);
        assertTrue(why.contains("render runs shared-low at 48000 Hz") && why.contains("capture mix is 44100 Hz"), why);
        assertEquals(WasapiNotice.Reason.RATE_MISMATCH, WasapiNotice.categorize(why), why);
        b.close();
        assertBalanced(f);
    }

    /** 终审 #4：两侧混音采样率相同、只是采集不支持独占格式 → format，不是 rate。 */
    @Test
    void sameRateCaptureExclusiveFailureIsAFormatReason() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.captureExclusiveRates = java.util.Set.of();
        WasapiBackend b = backend(f);
        b.open(opts(IN, "", true, ""));
        assertEquals(WasapiMode.SHARED_LOW, b.renderMode());
        String why = b.captureChain().reason(WasapiMode.EXCLUSIVE);
        assertEquals(WasapiNotice.Reason.FORMAT, WasapiNotice.categorize(why), why);
        b.close();
        assertBalanced(f);
    }

    @Test
    void captureMixRateDiffersFromRenderUsesSharedCaptureWithAutoConvert() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.captureMix = FakeWasapi.mix(44100, 2);
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, false);
        assertEquals(WasapiMode.SHARED_LOW, b.renderMode());
        assertEquals(WasapiMode.SHARED, b.captureMode());
        assertTrue(b.captureChain().reason(WasapiMode.SHARED_LOW).contains("rate"), b.modeSummary());
        FakeWasapi.FakeClient c = f.lastClient("capture");
        assertEquals(48000, MixFormat.parse(c.format).rate());
        assertNotEquals(0, c.flags & WasapiBackend.AUTOCONVERT_FLAGS);
        b.close();
        assertBalanced(f);
    }

    /** M5：InitializeSharedAudioStream 之后按引擎实际周期算。 */
    @Test
    void sharedLowUsesTheActualEnginePeriod() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.actualSharedPeriod = 256;
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, false);
        assertEquals(256, b.periodFrames());
        b.close();
        assertBalanced(f);
    }

    @Test
    void exclusiveBufferNotAlignedRetriesWithAlignedFramesOnAFreshClient() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.alignedFrames = 160;
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        assertEquals(WasapiMode.EXCLUSIVE, b.renderMode());
        assertEquals(160, b.periodFrames());
        FakeWasapi.FakeClient c = f.lastClient("capture");
        assertEquals(33333L, c.periodHns);   // round(160 * 1e7 / 48000)
        assertEquals(33333L, c.bufferHns);
        assertEquals(33333L, f.lastClient("render").periodHns);
        assertTrue(f.clients.stream().filter(x -> x.side().equals("render")).count() >= 2, "re-activated");
        b.close();
        assertBalanced(f);
    }

    @Test
    void parkingExclusiveReleasesTheDeviceAndResumeReopens() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        b.start((buf, n, g) -> {});
        assertTrue(b.pause());
        assertEquals(0, f.live(Kind.CLIENT), f.balance());
        assertEquals(0, f.live(Kind.DEVICE), f.balance());
        assertEquals(0, f.live(Kind.CAPTURE) + f.live(Kind.RENDER) + f.live(Kind.EVENT), f.balance());
        assertEquals(1, f.live(Kind.COM));
        b.resume();
        assertEquals(WasapiMode.EXCLUSIVE, b.renderMode());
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
        b.open(IN, OUT, 128, 0, false);
        b.start((buf, n, g) -> {});
        int clients = f.acquired.get(Kind.CLIENT).get();
        assertTrue(b.pause());
        assertEquals(2, f.live(Kind.CLIENT));
        assertFalse(f.lastClient("render").started);
        b.resume();
        assertTrue(f.calls.contains("Reset:render"));
        assertTrue(f.lastClient("render").started);
        assertEquals(clients, f.acquired.get(Kind.CLIENT).get(), "no re-activation for shared resume");
        b.close();
        assertBalanced(f);
    }

    /** M8：暂停时摘掉处理器；恢复后要重新 start(p) 才会再调用（引擎在这之间重建 DSP）。 */
    @Test
    void pauseDetachesTheProcessorUntilStartAgain() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, false);
        AtomicInteger calls = new AtomicInteger();
        b.start((buf, n, g) -> calls.incrementAndGet());
        waitFor(() -> calls.get() > 2);
        assertTrue(b.pause());
        b.resume();
        int c0 = calls.get();
        int w0 = f.waits.get();
        waitFor(() -> f.waits.get() > w0 + 10);
        assertEquals(c0, calls.get(), "old processor must not run after resume");
        b.start((buf, n, g) -> calls.incrementAndGet());
        waitFor(() -> calls.get() > c0);
        b.close();
        assertBalanced(f);
    }

    @Test
    void joinTimeoutLeavesObjectsUnreleasedThenTheAudioThreadCleansUpItself() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = new WasapiBackend(f, 2000, 100);
        b.open(IN, OUT, 128, 0, true);
        f.waitMode = 2;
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
        b.open(IN, OUT, 128, 0, true);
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
        b.open(IN, OUT, 128, 0, true);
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
        b.open(IN, OUT, 128, 0, true);
        f.waitMode = 1;
        b.start((buf, n, g) -> {});
        waitFor(() -> b.health() != WasapiBackend.Health.OK);
        assertEquals(WasapiBackend.Health.STALLED, b.health());
        b.close();
        assertBalanced(f);
    }

    /** I4：拔掉后事件不再来（看起来像超时）：探测一次，DEVICE_INVALIDATED → 断开而不是卡住。 */
    @Test
    void timeoutWithAnInvalidatedDeviceMeansDisconnected() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        f.waitMode = 1;                               // 事件不再来
        f.captureHr = AUDCLNT_E_DEVICE_INVALIDATED;   // 采集探测失败
        b.start((buf, n, g) -> {});
        waitFor(() -> b.health() != WasapiBackend.Health.OK);
        assertEquals(WasapiBackend.Health.DISCONNECTED, b.health());
        b.close();
        assertBalanced(f);
    }

    /** 终审 W1：电池没电的设备返回 AUDCLNT_E_RESOURCES_INVALIDATED：和 DEVICE_INVALIDATED 一样算断开（渲染、采集两侧）。 */
    @Test
    void resourcesInvalidatedMeansDisconnected() throws Exception {
        for (boolean capture : new boolean[]{false, true}) {
            FakeWasapi f = new FakeWasapi();
            WasapiBackend b = backend(f);
            b.open(IN, OUT, 128, 0, true);
            b.start((buf, n, g) -> {});
            if (capture) f.captureHr = AUDCLNT_E_RESOURCES_INVALIDATED;
            else f.renderHr = AUDCLNT_E_RESOURCES_INVALIDATED;
            waitFor(() -> b.health() != WasapiBackend.Health.OK);
            assertEquals(WasapiBackend.Health.DISCONNECTED, b.health(), capture ? "capture" : "render");
            assertTrue(b.lastError().contains("AUDCLNT_E_RESOURCES_INVALIDATED"), b.lastError());
            b.close();
            assertBalanced(f);
        }
    }

    /** 终审 W1：事件不再来、探测返回 RESOURCES_INVALIDATED（渲染 GetCurrentPadding / 采集 GetNextPacketSize）→ 断开，不是卡住。 */
    @Test
    void timeoutWithResourcesInvalidatedMeansDisconnected() throws Exception {
        for (boolean capture : new boolean[]{false, true}) {
            FakeWasapi f = new FakeWasapi();
            WasapiBackend b = backend(f);
            b.open(IN, OUT, 128, 0, true);
            f.waitMode = 1;
            if (capture) f.captureHr = AUDCLNT_E_RESOURCES_INVALIDATED;
            else f.renderHr = AUDCLNT_E_RESOURCES_INVALIDATED;
            b.start((buf, n, g) -> {});
            waitFor(() -> b.health() != WasapiBackend.Health.OK);
            assertEquals(WasapiBackend.Health.DISCONNECTED, b.health(), capture ? "capture probe" : "render probe");
            b.close();
            assertBalanced(f);
        }
    }

    @Test
    void comChangedModeMovesToAFreshThreadAndDoesNotUninitializeTheFirst() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.changedModeTimes = 1;
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        assertEquals(2, f.coInitThreads.size());
        assertNotEquals(f.coInitThreads.get(0), f.coInitThreads.get(1));
        b.close();
        assertBalanced(f);
        assertEquals(1, f.released.get(Kind.COM).get());
    }

    /** M9：新线程上又是 RPC_E_CHANGED_MODE → 打开失败（不在单线程套间里跑 WASAPI）。 */
    @Test
    void secondChangedModeIsAFailure() {
        FakeWasapi f = new FakeWasapi();
        f.changedModeTimes = 2;
        WasapiBackend b = backend(f);
        WasapiBackend.WasapiException e = assertThrows(WasapiBackend.WasapiException.class, () -> b.open(IN, OUT, 128, 0, true));
        assertTrue(e.getMessage().contains("RPC_E_CHANGED_MODE"), e.getMessage());
        b.close();
        assertBalanced(f);
        assertEquals(0, f.enumerators.get());
    }

    @Test
    void mmcssFailureIsNotFatal() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.mmcssWorks = false;
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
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

    /** M2：重开时名字必须找得到（不悄悄换成默认设备）。 */
    @Test
    void strictNamesFailInsteadOfFallingBack() {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        WasapiBackend.WasapiException e = assertThrows(WasapiBackend.WasapiException.class,
                () -> b.open(new WasapiBackend.Options("Nope", OUT, 128, 0, true, "", true)));
        assertTrue(e.getMessage().contains("Nope"), e.getMessage());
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

    /** 终审 #6：CreateEvent 失败的原因里带上 GetLastError（之前 WasapiNative.getLastError() 没有生产调用者）。 */
    @Test
    void createEventFailureReportsGetLastError() {
        FakeWasapi f = new FakeWasapi();
        f.fail("createEvent", E_POINTER);
        f.createEventOsError = 1450;   // ERROR_NO_SYSTEM_RESOURCES
        WasapiBackend b = backend(f);
        WasapiBackend.WasapiException e = assertThrows(WasapiBackend.WasapiException.class, () -> b.open(opts(IN, OUT, true, "")));
        assertTrue(e.getMessage().contains("CreateEvent failed (GetLastError=1450)"), e.getMessage());
        assertBalanced(f);
    }

    /** 终审 #2：共享低延迟 480 帧：只预填"一个周期 + 余量"，估算的设备部分按这个水位算（不是整个缓冲）。 */
    @Test
    void sharedLow480PrefillsOnlyTheTargetAndEstimatesFromIt() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.actualSharedPeriod = 480;
        WasapiBackend b = backend(f);
        b.open(opts(IN, OUT, false, ""));
        assertEquals(WasapiMode.SHARED_LOW, b.renderMode());
        assertEquals(480, b.periodFrames());
        assertEquals(960, b.renderBufferFrames());
        int target = WasapiDuplex.sharedTarget(480, 960, 48000);
        assertTrue(f.calls.contains("Prefill:" + target), f.calls.toString());
        assertFalse(f.calls.contains("Prefill:960"), f.calls.toString());
        var l = b.latency();
        assertEquals(target / 48.0 + 1.0, l.deviceMs(), 0.01);   // 水位 + 流延迟 1 ms
        System.out.println("shared-low 480 estimate: " + b.describe() + " -> " + l);
        b.close();
        assertBalanced(f);
    }

    @Test
    void latencyCombinesPlanStreamLatencyRenderWaitAndBacklog() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, true);
        var l = b.latency();
        // 输入：周期 3 ms + 流延迟 1 ms；处理块 3 ms；排队 ≥ 等下一次渲染 3 ms（M7）；设备：缓冲 3 ms + 流延迟 1 ms
        assertEquals(4.0, l.inputMs(), 0.01);
        assertEquals(3.0, l.blockMs(), 0.01);
        assertTrue(l.outputQueueMs() >= 3.0, "render wait " + l.outputQueueMs());
        assertEquals(4.0, l.deviceMs(), 0.01);
        b.close();
    }

    // ---------------------------------------------------------------- 独占看门狗：锁定的一侧跳过独占

    /** 看门狗锁定了采集设备：重开时采集直接走共享低延迟（不再试独占），渲染照常独占；原因能归到"独占不稳定"。 */
    @Test
    void lockedCaptureSideReopensAtSharedLow() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.exclusiveLockouts(java.util.Set.of(ExclusiveLockouts.key(true, IN)));
        b.open(IN, OUT, 128, 0, true);
        assertEquals(WasapiMode.SHARED_LOW, b.captureMode());
        assertEquals(WasapiMode.EXCLUSIVE, b.renderMode());
        assertTrue(b.captureChain().reason(WasapiMode.EXCLUSIVE).contains("exclusive unstable"), b.modeSummary());
        assertNull(b.renderChain().reason(WasapiMode.EXCLUSIVE), b.modeSummary());
        assertEquals(WasapiNotice.Reason.EXCLUSIVE_UNSTABLE, WasapiNotice.degradeReason(b.captureChain(), b.renderChain()));
        assertTrue(f.calls.stream().noneMatch(s -> s.startsWith("Initialize:capture:exclusive")), f.calls.toString());
        b.close();
        assertBalanced(f);
    }

    @Test
    void lockedRenderSideReopensAtSharedLowAndOtherDevicesAreUnaffected() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.exclusiveLockouts(java.util.Set.of(ExclusiveLockouts.key(false, OUT), ExclusiveLockouts.key(true, "Microphone (Realtek)")));
        b.open(IN, OUT, 128, 0, true);
        assertEquals(WasapiMode.EXCLUSIVE, b.captureMode());
        assertEquals(WasapiMode.SHARED_LOW, b.renderMode());
        assertTrue(b.renderChain().reason(WasapiMode.EXCLUSIVE).contains("exclusive unstable"), b.modeSummary());
        b.close();
        assertBalanced(f);
    }

    /**
     * 看门狗接在后端上（监视线程调 pollWatchdog）：假绑定层的循环一直欠载（像 iVCam 那样一直爆音）→ 触发，
     * 只锁采集那一侧（先怪采集），带上设备名和计数。用合成的时刻，不用等真的 4 秒（第一个完整 3 秒窗口）。
     */
    @Test
    void watchdogPollTripsOnAGlitchingExclusiveStreamAndBlamesCaptureFirst() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.exclusiveCaptureFlags = AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY;   // 像 iVCam：独占时每包都丢数据
        WasapiBackend b = backend(f);
        b.renderRateCheckForTest = false;   // 时刻是合成的，帧数是真时间的
        b.open(IN, OUT, 128, 0, true);
        b.start((buf, n, g) -> {});
        long t0 = 1_000_000_000_000L;
        assertFalse(b.pollWatchdog(t0));
        Thread.sleep(150);
        assertFalse(b.pollWatchdog(t0 + 1_100_000_000L));   // 宽限期（1 s）之后的基线
        Thread.sleep(300);
        assertFalse(b.pollWatchdog(t0 + 2_100_000_000L), "no full 3 s window yet");
        assertFalse(b.pollWatchdog(t0 + 3_100_000_000L), "no full 3 s window yet");
        assertTrue(b.pollWatchdog(t0 + 4_200_000_000L), b.stats());
        WasapiBackend.WatchdogTrip trip = b.watchdogTrip();
        assertNotNull(trip);
        assertTrue(trip.capture());
        assertEquals(IN, trip.device());
        assertTrue(trip.glitches() + trip.underruns() >= ExclusiveWatchdog.MIN_EVENTS_FOR_RATE, trip.toString());
        assertTrue(b.watchdogTripped());
        b.close();
        assertBalanced(f);
    }

    /** 两侧都不是独占：看门狗不管（共享模式本来就有自己的水位逻辑）。 */
    @Test
    void watchdogIgnoresSharedStreams() throws Exception {
        FakeWasapi f = new FakeWasapi();
        WasapiBackend b = backend(f);
        b.open(IN, OUT, 128, 0, false);
        b.start((buf, n, g) -> {});
        long t0 = 1_000_000_000_000L;
        b.pollWatchdog(t0);
        Thread.sleep(100);
        b.pollWatchdog(t0 + 600_000_000L);
        Thread.sleep(200);
        assertFalse(b.pollWatchdog(t0 + 1_700_000_000L));
        assertFalse(b.watchdogTripped());
        b.close();
        assertBalanced(f);
    }
}
