package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;
import static org.junit.jupiter.api.Assertions.*;

/** 远程混音的 WASAPI 共享输出流（假绑定层）：模式 / 设备选择、水位、断开 / 默认设备变化 / 卡住、释放、零分配。 */
class WasapiRemoteStreamTest {
    private final FakeWasapi fake = new FakeWasapi();
    private final WasapiRemoteStream s = new WasapiRemoteStream(fake);
    private final WasapiRemoteStream.Mixer silence = (out, n) -> java.util.Arrays.fill(out, 0, 2 * n, 0.25f);

    @AfterEach void tearDown() {
        s.close();
        assertEquals(0, fake.totalLive(), "everything released: " + fake.balance());
    }

    @Test void opensSharedLowOnTheMultimediaDefaultDeviceNeverExclusive() {
        fake.multimediaDefaultRender = "ren-1";
        String name = s.open("", true);
        assertEquals("Speakers (JAM BUDDY II)", name);
        assertTrue(fake.defaultRoles.contains(E_MULTIMEDIA), "follows eMultimedia like OpenAL Soft");
        assertTrue(s.followsDefault());
        FakeWasapi.FakeClient c = fake.lastClient("render");
        assertEquals("ren-1", c.deviceId);
        assertEquals("shared-low", c.initMode);
        // 与主引擎同一个周期：sharedLow(fundamental 48, min 128, max 480, 默认块 128) = 128
        assertEquals(128, c.sharedLowFrames);
        assertEquals(WasapiMode.SHARED_LOW, s.mode());
        assertTrue(fake.calls.contains("mmcssEnter:Pro Audio"));
        assertTrue(fake.calls.contains("Prefill:" + SharedFillTarget.initial(128, 256, 48000)), fake.calls.toString());
        assertTrue(c.started);
        assertFalse(fake.calls.stream().anyMatch(x -> x.contains("exclusive")), "never exclusive");
        WasapiRemoteStream.Stats st = s.stats();
        assertEquals(128, st.periodFrames());
        assertEquals(256, st.bufferFrames());
        assertEquals(128 * 1000.0 / 48000 + st.fillMs(), st.latencyMs(), 1e-9,
                "latency = max(stream latency 1 ms, one engine period 2.67 ms) + fill target");
        assertTrue(st.describe().contains("WASAPI shared-low 'Speakers (JAM BUDDY II)'"), st.describe());
    }

    @Test void respectsTheMinecraftDeviceSetting() {
        assertEquals("Speakers (JAM BUDDY II)", s.open("OpenAL Soft on Speakers (JAM BUDDY II)", true));
        assertFalse(s.followsDefault());
        assertEquals("ren-1", fake.lastClient("render").deviceId);
    }

    @Test void withoutIAudioClient3UsesPlainSharedWithADeeperBuffer() {
        fake.client3 = false;
        s.open("", true);
        FakeWasapi.FakeClient c = fake.lastClient("render");
        assertEquals("shared", c.initMode);
        assertEquals(WasapiRemoteStream.SHARED_BUFFER_HNS, c.bufferHns);
        assertEquals(0, c.flags & WasapiBackend.AUTOCONVERT_FLAGS, "mix format used as is");
        assertEquals(WasapiMode.SHARED, s.mode());
        assertEquals("IAudioClient3 unavailable", s.lowLatencyWhy());
    }

    @Test void nonFortyEightKMixLetsWindowsResample() {
        fake.renderMix = FakeWasapi.mix(44100, 2);
        s.open("", true);
        FakeWasapi.FakeClient c = fake.lastClient("render");
        assertEquals("shared", c.initMode, "shared-low cannot autoconvert");
        assertEquals(WasapiBackend.AUTOCONVERT_FLAGS, c.flags & WasapiBackend.AUTOCONVERT_FLAGS);
        assertEquals(48000, c.rate(), "we hand Windows 48 kHz float");
        assertEquals(WasapiFormat.Kind.FLOAT32, s.format().kind());
    }

    @Test void sharedLowInitFailureFallsBackToPlainSharedOnAFreshClient() {
        fake.fail("initialize:render:shared-low", AUDCLNT_E_UNSUPPORTED_FORMAT);
        s.open("", true);
        assertEquals(WasapiMode.SHARED, s.mode());
        assertTrue(s.lowLatencyWhy().startsWith("InitializeSharedAudioStream"), s.lowLatencyWhy());
        assertTrue(fake.calls.contains("Release:client:render"), "the half-initialised client is released");
    }

    @Test void plainSharedWhenAskedToSkipLowLatency() {
        s.open("", false);
        assertEquals(WasapiMode.SHARED, s.mode());
    }

    @Test void multiChannelMixPutsLeftRightOnTheFrontPair() {
        fake.renderMix = FakeWasapi.mix(48000, 6);
        s.open("", true);
        assertEquals(6, s.format().channels());
        assertEquals(0, s.stereoLeft());
        assertEquals(1, s.stereoRight());
    }

    @Test void openFailureReleasesEverythingAndSaysWhy() {
        fake.fail("activate:render", E_ACCESSDENIED_TEST);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> s.open("", true));
        assertTrue(e.getMessage().startsWith("activate:"), e.getMessage());
        assertEquals(0, fake.totalLive(), fake.balance());
    }

    static final int E_ACCESSDENIED_TEST = 0x80070005;

    @Test void eachWakeTopsUpToTheFillTargetAndStarvingRaisesIt() {
        s.open("", true);
        SharedFillTarget f = s.fill();
        int target = f.target();
        long before = fake.renderedFrames.get();
        fake.renderPadding = 100;
        assertEquals(S_OK, s.renderWake(silence));
        assertEquals(target - 100, fake.renderedFrames.get() - before);
        fake.renderPadding = 0;
        assertEquals(S_OK, s.renderWake(silence));
        assertEquals(Math.min(target + f.margin(), f.buffer()), f.target(), "starve raises one margin (capped by the buffer)");
        assertEquals(1, f.starves());
    }

    @Test void sharedLowThatKeepsStarvingAtItsFullBufferAsksToReopenDeeper() {
        s.open("", true);
        fake.renderPadding = 0;
        int r = S_OK;
        for (int i = 0; i < 40 && r == S_OK; i++) r = s.pump(silence);
        assertEquals(WasapiRemoteStream.REOPEN_DEEPER, r);
        assertTrue(s.fill().atCap());
    }

    @Test void plainSharedNeverAsksToReopenDeeper() {
        s.open("", false);
        fake.renderPadding = 0;
        for (int i = 0; i < 40; i++) assertEquals(S_OK, s.pump(silence));
    }

    @Test void deviceInvalidatedIsReportedAsADisconnect() {
        s.open("", true);
        assertEquals(S_OK, s.pump(silence));
        fake.renderHr = AUDCLNT_E_DEVICE_INVALIDATED;
        int r = s.pump(silence);
        assertTrue(deviceGone(r), name(r));
        fake.renderHr = AUDCLNT_E_RESOURCES_INVALIDATED;
        assertTrue(deviceGone(s.pump(silence)));
        fake.renderHr = S_OK;
    }

    @Test void eventsStoppingIsAStall() {
        s.open("", true);
        fake.waitMode = 1;
        int r = S_OK, n = 0;
        while (r == S_OK && n++ < 100) r = s.pump(silence);
        assertEquals(WasapiRemoteStream.REOPEN_STALLED, r);
        assertEquals(WasapiRemoteStream.STALL_MS / WasapiRemoteStream.WAIT_MS, n);
    }

    @Test void defaultDeviceChangeAsksToReopenWhenFollowingTheDefault() {
        long[] now = {0};
        s.clockForTest(() -> now[0]);
        s.open("", true);
        assertEquals(S_OK, s.pump(silence));
        fake.multimediaDefaultRender = "ren-1";
        assertEquals(S_OK, s.pump(silence), "checked only once a second");
        now[0] += 1_000_000_000L;
        assertEquals(WasapiRemoteStream.REOPEN_DEFAULT_CHANGED, s.pump(silence));
    }

    @Test void explicitDeviceIgnoresDefaultChanges() {
        long[] now = {0};
        s.clockForTest(() -> now[0]);
        s.open("Speakers (Realtek)", true);
        fake.multimediaDefaultRender = "ren-1";
        now[0] += 2_000_000_000L;
        assertEquals(S_OK, s.pump(silence));
    }

    @Test void hookSeesOutputLatencyAheadOfEachBlock() {
        long[] ahead = {-1};
        s.hook(a -> ahead[0] = a);
        s.open("", true);
        fake.renderPadding = 96;   // 2 ms at 48 kHz
        s.renderWake(silence);
        assertEquals(2666 + 2000, ahead[0], "max(stream latency 1 ms, period 128 frames) + 96 queued frames");
    }

    @Test void closeIsCompleteAndIdempotent() {
        s.open("", true);
        s.close();
        s.close();
        assertEquals(0, fake.totalLive(), fake.balance());
        assertTrue(fake.calls.contains("mmcssLeave"));
        assertTrue(fake.calls.contains("Stop:render"));
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    @Test void renderPathAllocatesNothing() {
        s.open("", true);
        WasapiRemoteStream.Mixer m = silence;
        int[] pads = {0, 100, 272, 50};
        for (int i = 0; i < 200_000; i++) {   // 预热（JIT）
            fake.renderPadding = pads[i & 3];
            s.renderWake(m);
        }
        long a0 = allocated();
        for (int i = 0; i < 20_000; i++) {
            fake.renderPadding = pads[i & 3];
            s.renderWake(m);
        }
        long a = allocated() - a0;
        assertTrue(a >= 0 && a <= 4096, "render path allocated " + a + " bytes over 20000 wakes");
    }

    // ---- review fixes

    @Test void sharedLowIsSkippedWhenItsPeriodIsNotBelowTheDefaultPeriod() {
        fake.defaultPeriodHns = 26666;   // 默认周期 128 帧：共享低延迟要的 128 没有好处
        s.open("", true, 128);
        assertEquals(WasapiMode.SHARED, s.mode());
        assertTrue(s.lowLatencyWhy().startsWith("shared-low period 128 frames is not below the default period 128"), s.lowLatencyWhy());
    }

    @Test void reopeningTheSameStreamObjectStartsFromACleanMode() {
        s.open("", true);
        assertEquals(WasapiMode.SHARED_LOW, s.mode());
        s.close();
        fake.client3 = false;
        s.open("", true);
        assertEquals(WasapiMode.SHARED, s.mode(), "stale shared-low state must not skip the plain-shared Initialize");
        assertEquals("shared", fake.lastClient("render").initMode);
    }

    @Test void failedStreamLatencyIsLoggedAndMarkedInTheEstimate() {
        fake.streamLatencyHr = 0x80004005;
        s.open("", true);
        assertTrue(s.stats().describe().contains("streamLatency=?(GetStreamLatency failed; using device period)"), s.stats().describe());
    }

    @Test void aThrowingHookCannotBreakTheGetReleasePairing() {
        s.hook(a -> { throw new IllegalStateException("hook"); });
        s.open("", true);
        long before = fake.renderedFrames.get();
        fake.renderPadding = 100;
        assertEquals(S_OK, s.renderWake(silence));
        assertTrue(fake.renderedFrames.get() > before, "block still written and released");
        assertEquals(S_OK, s.renderWake(silence), "next GetBuffer is not blocked by an unreleased buffer");
    }

    @Test void openFailureCarriesItsHresultAndTransientOnesAreRecognised() {
        fake.fail("device:render", E_NOTFOUND);
        WasapiRemoteStream.OpenFailed e = assertThrows(WasapiRemoteStream.OpenFailed.class, () -> s.open("", true));
        assertEquals(E_NOTFOUND, e.hr());
        assertTrue(WasapiRemoteStream.transientFailure(E_NOTFOUND));
        assertTrue(WasapiRemoteStream.transientFailure(AUDCLNT_E_DEVICE_INVALIDATED));
        assertTrue(WasapiRemoteStream.transientFailure(AUDCLNT_E_RESOURCES_INVALIDATED));
        assertTrue(WasapiRemoteStream.transientFailure(AUDCLNT_E_DEVICE_IN_USE));
        assertFalse(WasapiRemoteStream.transientFailure(0x80070005));
        assertFalse(WasapiRemoteStream.transientFailure(0));
    }

    // ---- mp-test3 fixes

    @Test void unreportedStreamLatencyUsesOneDevicePeriodInBothEstimates() {
        fake.client3 = false;            // 普通共享：周期 480（10 ms），像 mp-test3 的蓝牙耳机
        fake.streamLatencyHns = 0;       // 设备不报流延迟
        long[] ahead = {-1};
        s.hook(a -> ahead[0] = a);
        s.open("", true);
        WasapiRemoteStream.Stats st = s.stats();
        assertEquals(10.0 + st.fillMs(), st.latencyMs(), 1e-9, "open-line latency = device period + fill");
        assertTrue(st.describe().contains("unreported; using device period"), st.describe());
        fake.renderPadding = 72;
        s.renderWake(silence);
        assertEquals(10_000 + 1_500, ahead[0], "per-block out = device period + 72 frames ahead");
        assertEquals(st.latencyMs(), 10.0 + st.fillMs(), 1e-9);
    }

    @Test void reportedStreamLatencyLargerThanThePeriodIsUsedAsIs() {
        fake.client3 = false;
        fake.streamLatencyHns = 300_000;   // 30 ms > 10 ms 周期
        s.open("", true);
        assertEquals(30.0 + s.stats().fillMs(), s.stats().latencyMs(), 1e-9);
    }

    @Test void bluetoothEndpointIsFlagged() {
        fake.renderDevices.add(new MMDeviceEnumerator.DeviceInfo("ren-2", "Headphones (WH-1000XM5)"));
        fake.multimediaDefaultRender = "ren-2";
        s.open("", true);
        assertTrue(s.bluetooth());
        assertTrue(s.stats().describe().contains("bluetooth=true (codec/radio latency not included, typically 100-200 ms)"), s.stats().describe());
    }

    @Test void wiredEndpointIsNotFlagged() {
        s.open("", true);
        assertFalse(s.bluetooth());
        assertFalse(s.stats().describe().contains("bluetooth"));
    }

    @Test void pickDeviceBySubstringOrEnumerationIndex() {
        java.util.List<String> n = java.util.List.of("Speakers (Realtek)", "Headphones (WH-1000XM5)");
        assertEquals("Headphones (WH-1000XM5)", WasapiRemoteStream.pickDevice("wh-1000", n));
        assertEquals("Speakers (Realtek)", WasapiRemoteStream.pickDevice("#0", n));
        assertEquals("Headphones (WH-1000XM5)", WasapiRemoteStream.pickDevice("#1", n));
        assertNull(WasapiRemoteStream.pickDevice("#2", n));
        assertNull(WasapiRemoteStream.pickDevice("#x", n));
        assertNull(WasapiRemoteStream.pickDevice("nothing", n));
        assertNull(WasapiRemoteStream.pickDevice(null, n));
        assertNull(WasapiRemoteStream.pickDevice("  ", n));
    }

    @Test void forcedDeviceOverridesMinecraftsDevice() {
        s.forceDevice("#1");
        assertEquals("Speakers (JAM BUDDY II)", s.open("Speakers (Realtek)", true));
        assertEquals("ren-1", fake.lastClient("render").deviceId);
        assertFalse(s.followsDefault());
    }

    @Test void forcedDeviceThatMatchesNothingFallsBackToTheNormalChoice() {
        s.forceDevice("no such device");
        assertEquals("Speakers (Realtek)", s.open("", true));
        assertTrue(s.followsDefault());
    }

    @Test void hotPathIsDescribedForTheProbe() {
        s.open("", true);
        assertEquals("client direct=true render direct=true", s.hotPath());
    }
}
