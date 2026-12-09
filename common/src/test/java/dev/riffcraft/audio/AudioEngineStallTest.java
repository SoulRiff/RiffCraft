package dev.riffcraft.audio;

import dev.riffcraft.audio.io.AudioBackend;
import dev.riffcraft.audio.io.LatencyEstimate;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AudioEngineStallTest {
    static final AtomicInteger opens = new AtomicInteger(), closes = new AtomicInteger();

    /** 读几块后卡住（stalled）。stallAlways：新开的也卡；否则只有"恢复过"的才卡。 */
    static class StallFake implements AudioBackend {
        final boolean stallAlways;
        boolean resumed;
        int reads;
        StallFake(boolean stallAlways) { this.stallAlways = stallAlways; }
        @Override public void open(String i, String o, int b) { opens.incrementAndGet(); }
        @Override public boolean readBlock(int ch, float g, float[] out) throws Exception {
            Thread.sleep(2);
            return ++reads < 4 || !(stallAlways || resumed);
        }
        @Override public boolean stalled() { return true; }
        @Override public void writeBlock(float[] m, float l, float r) {}
        @Override public LatencyEstimate latency() { return LatencyEstimate.UNKNOWN; }
        @Override public String name() { return "StallFake"; }
        @Override public String warning() { return ""; }
        @Override public boolean pause() { return true; }
        @Override public void resume() { resumed = true; reads = 0; }
        @Override public void close() { closes.incrementAndGet(); }
    }

    private static void waitFor(java.util.function.BooleanSupplier c) throws Exception {
        long end = System.currentTimeMillis() + 3000;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) fail("timed out");
            Thread.sleep(5);
        }
    }

    private static AudioEngine engine(boolean stallAlways) {
        opens.set(0); closes.set(0);
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = () -> new StallFake(stallAlways);
        return e;
    }

    @Test
    void stallAfterResumeReopensFreshAndKeepsPlaying() throws Exception {
        AudioEngine e = engine(false);
        e.start("", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> "OK".equals(e.status()));
        e.stop();
        waitFor(e::devicesKept);
        e.start("", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> opens.get() == 2);          // resumed one stalled -> fresh open
        Thread.sleep(150);
        assertTrue(e.isRunning());
        assertEquals("OK", e.status());
        assertEquals(1, closes.get());            // only the stalled parked one
        e.stop();
    }

    @Test
    void freshStallRetriesOnceThenReportsInputStalled() throws Exception {
        AudioEngine e = engine(true);
        e.start("", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> "gui.riffcraft.input_stalled".equals(e.status()));
        assertEquals(2, opens.get());
        waitFor(() -> closes.get() == 2);
        assertEquals("gui.riffcraft.input_stalled", e.warning());
        waitFor(() -> !e.isRunning());
    }

    /** 读几块后返回 false，但不是卡住（stalled=false）：真拔掉了。 */
    static final class UnplugFake implements AudioBackend {
        int reads;
        @Override public void open(String i, String o, int b) { opens.incrementAndGet(); }
        @Override public boolean readBlock(int ch, float g, float[] out) throws Exception { Thread.sleep(2); return ++reads < 4; }
        @Override public boolean stalled() { return false; }
        @Override public void writeBlock(float[] m, float l, float r) {}
        @Override public LatencyEstimate latency() { return LatencyEstimate.UNKNOWN; }
        @Override public String name() { return "UnplugFake"; }
        @Override public String warning() { return ""; }
        @Override public void close() { closes.incrementAndGet(); }
    }

    @Test
    void realUnplugIsReportedNotReopened() throws Exception {
        opens.set(0); closes.set(0);
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = UnplugFake::new;
        e.start("Mic", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> "gui.riffcraft.device_disconnected".equals(e.status()));
        waitFor(() -> !e.isRunning());
        assertEquals(1, opens.get());
    }

    @Test
    void stallWhoseReopenFallsBackToDefaultMicIsAnUnplug() throws Exception {
        opens.set(0); closes.set(0);
        AudioEngine e = new AudioEngine();
        AtomicInteger made = new AtomicInteger();
        e.testBackendFactory = () -> made.getAndIncrement() == 0 ? new StallFake(true) : new StallFake(false) {
            @Override public String warning() { return "gui.riffcraft.input_fallback|Mic|default"; }   // 设定的输入没了，开到了默认麦克风
        };
        e.start("Mic", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> "gui.riffcraft.device_disconnected".equals(e.status()));
        waitFor(() -> !e.isRunning());
        assertEquals(2, opens.get());
        waitFor(() -> closes.get() == 2);          // 开到默认麦克风的那个也关掉了，不会悄悄换麦克风继续弹
        assertFalse(e.devicesKept());
    }

    /** 像那位用户的声卡：暂停时停掉采集、恢复后采集就卡住；暂停时采集不停就没事。支持只重开采集。 */
    static class CaptureFake implements AudioBackend {
        static final AtomicInteger captureReopens = new AtomicInteger();
        boolean keepCapture, stoppedInPause, resumed;
        int reads;
        @Override public void open(String i, String o, int b) { opens.incrementAndGet(); }
        @Override public boolean readBlock(int ch, float g, float[] out) throws Exception {
            Thread.sleep(2);
            return !(resumed && stoppedInPause && ++reads >= 4);
        }
        @Override public boolean stalled() { return true; }
        @Override public boolean reopenCapture() { captureReopens.incrementAndGet(); resumed = false; reads = 0; return true; }
        @Override public void keepCaptureWhilePaused(boolean keep) { keepCapture = keep; }
        @Override public void writeBlock(float[] m, float l, float r) {}
        @Override public LatencyEstimate latency() { return LatencyEstimate.UNKNOWN; }
        @Override public String name() { return "CaptureFake"; }
        @Override public String warning() { return ""; }
        @Override public boolean pause() { stoppedInPause = !keepCapture; return true; }
        @Override public void resume() { resumed = true; reads = 0; }
        @Override public void close() { closes.incrementAndGet(); }
    }

    @Test
    void stallAfterResumeReopensOnlyCaptureAndNextStartDoesNotStallAgain() throws Exception {
        opens.set(0); closes.set(0); CaptureFake.captureReopens.set(0);
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = CaptureFake::new;
        e.start("", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> "OK".equals(e.status()));
        e.stop();
        waitFor(e::devicesKept);
        e.start("", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> CaptureFake.captureReopens.get() == 1);
        Thread.sleep(100);
        assertTrue(e.isRunning());
        assertEquals("OK", e.status());
        assertEquals(1, opens.get());              // 只重开了采集，播放设备/上下文没动
        assertEquals(0, closes.get());
        e.stop();
        waitFor(e::devicesKept);
        e.start("", "", "auto", 0, 128, 1, 1, -100);
        Thread.sleep(150);
        assertTrue(e.isRunning());
        assertEquals("OK", e.status());
        assertEquals(1, CaptureFake.captureReopens.get());   // 这套设备暂停时采集不停 → 恢复后不再卡、不再重开
        assertEquals(1, opens.get());
        e.stop();
    }

    /**
     * 终审 #5：只重开采集时一个采集设备都打不开（OpenAlBackend.reopenCapture 在 capDev == 0 时返回 false）
     * → 引擎关掉整套、重新打开，而不是带着没有采集设备的后端接着跑。
     */
    @Test
    void captureOnlyReopenThatFindsNoDeviceFallsBackToAFullReopen() throws Exception {
        opens.set(0); closes.set(0); CaptureFake.captureReopens.set(0);
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = () -> new CaptureFake() {
            @Override public boolean reopenCapture() { captureReopens.incrementAndGet(); return false; }
        };
        e.start("", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> "OK".equals(e.status()));
        e.stop();
        waitFor(e::devicesKept);
        e.start("", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> CaptureFake.captureReopens.get() == 1 && opens.get() == 2);
        Thread.sleep(100);
        assertEquals(1, closes.get(), "the backend without a capture device was closed");
        assertTrue(e.isRunning());
        assertEquals("OK", e.status());
        e.stop();
    }

    @Test
    void stalledMessageSuggestsTheOtherBackend() {
        assertEquals("gui.riffcraft.input_stalled.openal", AudioEngine.stalledStatusKey("OpenAL"));
        assertEquals("gui.riffcraft.input_stalled.javasound", AudioEngine.stalledStatusKey("Java Sound"));
        assertEquals("gui.riffcraft.input_stalled", AudioEngine.stalledStatusKey("StallFake"));
    }
}
