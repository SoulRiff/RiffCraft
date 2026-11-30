package dev.riffcraft.audio;

import dev.riffcraft.audio.io.AudioBackend;
import dev.riffcraft.audio.io.LatencyEstimate;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AudioEngineStallTest {
    static final AtomicInteger opens = new AtomicInteger(), closes = new AtomicInteger();

    /** 读几块后卡住（stalled）。stallAlways：新开的也卡；否则只有"恢复过"的才卡。 */
    static final class StallFake implements AudioBackend {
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
}
