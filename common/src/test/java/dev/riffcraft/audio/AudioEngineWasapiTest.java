package dev.riffcraft.audio;

import dev.riffcraft.audio.io.AudioBackend;
import dev.riffcraft.audio.io.LatencyEstimate;
import dev.riffcraft.audio.io.wasapi.CrashSentinel;
import dev.riffcraft.audio.io.wasapi.FakeWasapi;
import dev.riffcraft.audio.io.wasapi.WasapiBackend;
import dev.riffcraft.audio.io.wasapi.WasapiIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** 引擎接入 WASAPI（假绑定层）：成功运行、暂存/恢复、失败退回 OpenAL、崩溃哨兵、断开/卡住语义。 */
class AudioEngineWasapiTest {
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

    private AudioEngine engine(FakeWasapi f) {
        AudioEngine e = new AudioEngine();
        e.testWasapiFactory = () -> { created.incrementAndGet(); return new WasapiBackend(f, 2000, 500); };
        e.testBackendFactory = FallbackFake::new;
        e.wasapiSentinel = new CrashSentinel(dir.resolve("riffcraft-wasapi.lock"), System::nanoTime);
        FallbackFake.opens.set(0);
        return e;
    }

    private static void waitFor(java.util.function.BooleanSupplier c) throws Exception {
        long end = System.currentTimeMillis() + 4000;
        while (!c.getAsBoolean()) {
            if (System.currentTimeMillis() > end) fail("timed out");
            Thread.sleep(5);
        }
    }

    private static void start(AudioEngine e) {
        e.start("", "", "wasapi", 0, 128, 1, 1, -100);
    }

    @Test
    void runsOnWasapiArmsTheSentinelAndDisarmsOnStop() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        assertTrue(e.backendName().startsWith("WASAPI"), e.backendName());
        assertTrue(e.isRunning());
        assertTrue(Files.exists(dir.resolve("riffcraft-wasapi.lock")), "armed during the first 5 s");
        assertEquals(0, FallbackFake.opens.get());
        e.stop();
        waitFor(e::devicesKept);
        assertFalse(Files.exists(dir.resolve("riffcraft-wasapi.lock")), "disarmed when stopped");
        // 再开始：从暂存恢复，不新建后端
        start(e);
        waitFor(() -> "OK".equals(e.status()) && e.isRunning());
        assertEquals(1, created.get());
        e.stop();
        waitFor(e::devicesKept);
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    @Test
    void wasapiFailureFallsBackToOpenAlWithReason() throws Exception {
        FakeWasapi f = new FakeWasapi();
        f.fail("createEnumerator", WasapiIds.E_NOINTERFACE);
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> FallbackFake.opens.get() == 1 && "OK".equals(e.status()));
        assertEquals("OpenAL", e.backendName());
        assertTrue(e.warning().contains("WASAPI"), e.warning());
        assertFalse(Files.exists(dir.resolve("riffcraft-wasapi.lock")));
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    @Test
    void leftOverLockSkipsWasapiForThisRunAndRaisesTheNotice() throws Exception {
        Files.writeString(dir.resolve("riffcraft-wasapi.lock"), "wasapi-init\n");
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> FallbackFake.opens.get() == 1 && "OK".equals(e.status()));
        assertEquals(0, created.get(), "WASAPI not attempted after a crash");
        assertTrue(e.wasapiCrashNotice());
        assertFalse(Files.exists(dir.resolve("riffcraft-wasapi.lock")));
        e.stop();
        // 同一次游戏里再开始也不碰 WASAPI
        start(e);
        waitFor(() -> FallbackFake.opens.get() >= 1 && "OK".equals(e.status()) && e.isRunning());
        assertEquals(0, created.get());
        e.stop();
    }

    @Test
    void healthyAfterFiveSecondsDeletesTheLockWhileRunning() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        // 哨兵时钟往回拨 10 秒：初始化时刻看起来是 10 秒前，第一轮监视就算健康
        e.wasapiSentinel = new CrashSentinel(dir.resolve("riffcraft-wasapi.lock"), () -> System.nanoTime() - 10_000_000_000L);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        waitFor(() -> !Files.exists(dir.resolve("riffcraft-wasapi.lock")));
        assertTrue(e.isRunning());
        e.stop();
        e.shutdown();
        waitFor(() -> f.totalLive() == 0);
    }

    @Test
    void deviceInvalidatedReportsDisconnected() throws Exception {
        FakeWasapi f = new FakeWasapi();
        AudioEngine e = engine(f);
        start(e);
        waitFor(() -> "OK".equals(e.status()));
        f.renderHr = WasapiIds.AUDCLNT_E_DEVICE_INVALIDATED;
        waitFor(() -> "gui.riffcraft.device_disconnected".equals(e.status()));
        waitFor(() -> !e.isRunning());
        waitFor(() -> f.totalLive() == 0);
        assertFalse(e.devicesKept(), "a disconnected stream is closed, not parked");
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
}
