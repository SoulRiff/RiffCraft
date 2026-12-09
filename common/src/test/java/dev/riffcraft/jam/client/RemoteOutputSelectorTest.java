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

    private static void waitFor(BooleanSupplier c) throws InterruptedException {
        long end = System.nanoTime() + 5_000_000_000L;
        while (!c.getAsBoolean()) {
            assertTrue(System.nanoTime() < end, "timed out");
            Thread.sleep(5);
        }
    }
}
