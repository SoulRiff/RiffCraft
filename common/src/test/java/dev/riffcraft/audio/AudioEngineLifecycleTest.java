package dev.riffcraft.audio;

import dev.riffcraft.audio.io.AudioBackend;
import dev.riffcraft.audio.io.LatencyEstimate;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AudioEngineLifecycleTest {
    /** 假后端：按实时节奏"读"块；close 可以人为变慢；统计同时打开的实例数。 */
    static final class FakeBackend implements AudioBackend {
        static final AtomicInteger open = new AtomicInteger(), maxOpen = new AtomicInteger();
        final long closeMs;
        FakeBackend(long closeMs) { this.closeMs = closeMs; }
        @Override public void open(String i, String o, int block) {
            maxOpen.accumulateAndGet(open.incrementAndGet(), Math::max);
        }
        @Override public boolean readBlock(int ch, float g, float[] out) throws Exception { Thread.sleep(3); return true; }
        @Override public void writeBlock(float[] m, float l, float r) {}
        @Override public LatencyEstimate latency() { return LatencyEstimate.UNKNOWN; }
        @Override public String name() { return "Fake"; }
        @Override public String warning() { return ""; }
        @Override public void close() {
            try { Thread.sleep(closeMs); } catch (InterruptedException ignored) {}
            open.decrementAndGet();
        }
    }

    private static AudioEngine engine(long closeMs) {
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = () -> new FakeBackend(closeMs);
        return e;
    }

    private static void start(AudioEngine e) {
        e.start("", "", "auto", 0, 128, 1, 1, -100);
    }

    @Test
    void stopDoesNotFreezeCaller() throws Exception {
        AudioEngine e = engine(0);
        start(e);
        Thread.sleep(50);
        long t0 = System.nanoTime();
        e.stop();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(ms < 300, "stop() blocked for " + ms + " ms");
        assertFalse(e.isRunning());
    }

    @Test
    void restartNeverOverlapsBackends() throws Exception {
        FakeBackend.open.set(0);
        FakeBackend.maxOpen.set(0);
        AudioEngine e = engine(1500);   // 关闭比 stop 的等待时间还慢
        start(e);
        Thread.sleep(50);
        start(e);                        // 立刻重启
        Thread.sleep(2500);
        assertTrue(e.isRunning());
        assertEquals(1, FakeBackend.maxOpen.get(), "two backends were open at the same time");
        e.stop();
    }

    /** 支持暂停的假后端（像 OpenAL）：统计打开/恢复/关闭次数。 */
    static class ParkableFake implements AudioBackend {
        static final AtomicInteger opens = new AtomicInteger(), resumes = new AtomicInteger(), closes = new AtomicInteger();
        static void reset() { opens.set(0); resumes.set(0); closes.set(0); }
        @Override public void open(String i, String o, int block) throws Exception { Thread.sleep(100); opens.incrementAndGet(); }
        @Override public boolean readBlock(int ch, float g, float[] out) throws Exception { Thread.sleep(3); return true; }
        @Override public void writeBlock(float[] m, float l, float r) {}
        @Override public LatencyEstimate latency() { return LatencyEstimate.UNKNOWN; }
        @Override public String name() { return "Parkable"; }
        @Override public String warning() { return ""; }
        @Override public boolean pause() { return true; }
        @Override public void resume() { resumes.incrementAndGet(); }
        @Override public void close() { closes.incrementAndGet(); }
    }

    private static AudioEngine parkable() {
        ParkableFake.reset();
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = ParkableFake::new;
        return e;
    }

    private static void waitFor(java.util.function.BooleanSupplier c) throws Exception {
        long end = System.currentTimeMillis() + 3000;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) fail("timed out");
            Thread.sleep(5);
        }
    }

    @Test
    void stopKeepsDevicesAndRestartReusesThem() throws Exception {
        AudioEngine e = parkable();
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        e.stop();
        waitFor(e::devicesKept);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        assertEquals(1, ParkableFake.opens.get(), "restart reopened the devices");
        assertEquals(1, ParkableFake.resumes.get());
        assertEquals(0, ParkableFake.closes.get());
        e.stop();
    }

    @Test
    void prewarmOpensInBackgroundWithoutRunning() throws Exception {
        AudioEngine e = parkable();
        long t0 = System.nanoTime();
        e.prewarm("", "", "auto", 0, 128, 1, 1, -100);
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 50, "prewarm blocked the caller");
        assertFalse(e.isRunning(), "prewarm must not count as playing");
        waitFor(e::devicesKept);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        assertEquals(1, ParkableFake.opens.get());
        assertEquals(1, ParkableFake.resumes.get());
        e.stop();
    }

    @Test
    void changedDeviceClosesKeptAndReopens() throws Exception {
        AudioEngine e = parkable();
        e.prewarm("", "", "auto", 0, 128, 1, 1, -100);
        waitFor(e::devicesKept);
        e.start("Other Mic", "", "auto", 0, 128, 1, 1, -100);
        waitFor(() -> "OK".equals(e.status()));
        assertEquals(2, ParkableFake.opens.get());
        assertEquals(0, ParkableFake.resumes.get());
        assertEquals(1, ParkableFake.closes.get());
        e.stop();
    }

    @Test
    void shutdownClosesKeptDevices() throws Exception {
        AudioEngine e = parkable();
        e.prewarm("", "", "auto", 0, 128, 1, 1, -100);
        waitFor(e::devicesKept);
        e.shutdown();
        waitFor(() -> ParkableFake.closes.get() == 1);
        assertFalse(e.devicesKept());
        assertFalse(e.isRunning());
    }

    @Test
    void failingDeviceIsClosedNotKept() throws Exception {
        ParkableFake.reset();
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = () -> new ParkableFake() {
            @Override public boolean readBlock(int ch, float g, float[] out) { return false; }   // 设备断开
        };
        start(e);
        waitFor(() -> !e.isRunning());
        waitFor(() -> ParkableFake.closes.get() == 1);
        assertFalse(e.devicesKept());
    }

    // ---------------- 麦克风标志：采集开着就亮

    @Test
    void capturingFollowsTheDevice() throws Exception {
        AudioEngine e = parkable();
        assertFalse(e.capturing());
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        assertTrue(e.capturing());
        e.stop();
        waitFor(() -> !e.capturing());
        assertTrue(e.devicesKept(), "parked with capture stopped: no indicator");
        e.shutdown();
    }

    @Test
    void capturingStaysOnWhenAParkedDeviceKeepsCapturing() throws Exception {
        ParkableFake.reset();
        var keep = new java.util.concurrent.atomic.AtomicBoolean();
        var stall = new java.util.concurrent.atomic.AtomicBoolean();
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = () -> new ParkableFake() {
            @Override public void keepCaptureWhilePaused(boolean k) { keep.set(k); }
            @Override public boolean stalled() { return true; }
            @Override public boolean reopenCapture() { return true; }
            @Override public boolean readBlock(int ch, float g, float[] out) throws Exception {
                Thread.sleep(3);
                return !stall.getAndSet(false);
            }
        };
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        e.stop();
        waitFor(e::devicesKept);
        stall.set(true);   // 恢复后采集卡住一次：之后停止演奏时采集不停
        start(e);
        waitFor(() -> "OK".equals(e.status()) && !stall.get());
        e.stop();
        waitFor(e::devicesKept);
        assertTrue(keep.get());
        assertTrue(e.capturing(), "the device is still capturing, so the indicator must stay on");
        e.shutdown();
        waitFor(() -> !e.capturing());
    }

    @Test
    void capturingEndsWhenTheDeviceFails() throws Exception {
        AudioEngine e = new AudioEngine();
        e.testBackendFactory = () -> new ParkableFake() {
            @Override public void open(String i, String o, int block) throws Exception { throw new IllegalStateException("no device"); }
        };
        start(e);
        waitFor(() -> !e.isRunning());
        assertFalse(e.capturing());
    }
}
