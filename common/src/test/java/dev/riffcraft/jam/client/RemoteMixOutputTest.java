package dev.riffcraft.jam.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

/** 输出线程的打开/重开/放弃逻辑，用假设备驱动（不碰真 OpenAL）。 */
class RemoteMixOutputTest {
    private final List<String> events = new ArrayList<>();
    /** 设备名 → 打开时的行为。 */
    private final Map<String, Runnable> onOpen = new ConcurrentHashMap<>();
    /** 设备名 → 每次 pump 时的行为（可用来把输出线程卡住）。 */
    private final Map<String, Runnable> onPump = new ConcurrentHashMap<>();
    private final RemoteMixOutput out = new RemoteMixOutput(new RemoteMix.Bus(RemoteMix.BLOCK_FRAMES), Fake::new);

    /** 设备名 → 假设备报告的输出延迟（微秒）。 */
    private final Map<String, Long> latency = new ConcurrentHashMap<>();

    private final class Fake implements RemoteMixOutput.Device {
        private String name = "";
        @Override public long latencyMicros() { return latency.getOrDefault(name, -1L); }
        @Override public String open(String name) {
            this.name = name;
            log("open:" + name);
            Runnable r = onOpen.get(name);
            if (r != null) r.run();
            return name;
        }
        @Override public boolean pump(RemoteMix.Bus bus) {
            Runnable r = onPump.get(name);
            if (r != null) r.run();
            return true;
        }
        @Override public void close() { log("close"); }
    }

    private void log(String e) { synchronized (events) { events.add(e); } }

    private List<String> events() { synchronized (events) { return List.copyOf(events); } }

    private long count(String e) { return events().stream().filter(e::equals).count(); }

    private static void waitFor(BooleanSupplier c) throws InterruptedException {
        long end = System.nanoTime() + 3_000_000_000L;
        while (!c.getAsBoolean()) {
            assertTrue(System.nanoTime() < end, "timed out");
            Thread.sleep(5);
        }
    }

    @AfterEach void tearDown() { out.stop(); }

    @Test void firstStartWithNonDefaultDeviceOpensExactlyOnce() throws Exception {
        out.start("Speakers");
        waitFor(() -> count("open:Speakers") == 1);
        Thread.sleep(150);
        assertEquals(List.of("open:Speakers"), events(), "no close/reopen on first start");
        assertEquals(OutputStatus.State.OK, out.status().state());
        out.stop();
        assertEquals(List.of("open:Speakers", "close"), events());
        assertEquals(OutputStatus.State.OFF, out.status().state());
    }

    /** 每次 pump 后把设备的"渲染到出声"延迟发布出来（录音节拍器补偿用）；停了回到 −1（未知）。 */
    @Test void publishesOutputLatency() throws Exception {
        assertEquals(-1, out.outLatencyMicros());
        latency.put("L", 45_000L);
        out.start("L");
        waitFor(() -> out.outLatencyMicros() == 45_000L);
        latency.put("L", 52_000L);
        waitFor(() -> out.outLatencyMicros() == 52_000L);
        out.stop();
        assertEquals(-1, out.outLatencyMicros());
    }

    @Test void realDeviceChangeClosesOnceAndReopensOnce() throws Exception {
        out.start("A");
        waitFor(() -> count("open:A") == 1);
        out.start("A");   // 同一个设备：什么都不做
        out.start("B");
        waitFor(() -> count("open:B") == 1);
        Thread.sleep(150);
        assertEquals(List.of("open:A", "close", "open:B"), events());
    }

    @Test void leftoverChangeFlagDoesNotCauseDoubleOpen() throws Exception {
        CountDownLatch inPump = new CountDownLatch(1), release = new CountDownLatch(1);
        onPump.put("A", () -> {
            inPump.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        });
        out.start("A");
        assertTrue(inPump.await(2, TimeUnit.SECONDS));   // 旧线程卡在 pump 里，消费不了标记
        out.start("B");   // 置了"换设备"标记
        out.stop();       // join 超时返回；旧线程还活着，标记还留着
        out.start("C");
        assertFalse(out.running(), "start refused while the stale thread is alive");
        Thread.sleep(100);
        assertEquals(0, count("open:C"));
        release.countDown();
        // start 每 tick 都会调：旧线程结束后就能开
        waitFor(() -> { out.start("C"); return out.running(); });
        waitFor(() -> count("open:C") >= 1);
        Thread.sleep(150);
        assertEquals(1, count("open:C"), "opened C more than once: " + events());
        assertEquals(OutputStatus.State.OK, out.status().state());
    }

    @Test void staleThreadCannotOverwriteStatus() throws Exception {
        CountDownLatch inOpen = new CountDownLatch(1), release = new CountDownLatch(1);
        onOpen.put("A", () -> {
            inOpen.countDown();
            try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        });
        out.start("A");
        assertTrue(inOpen.await(2, TimeUnit.SECONDS));
        out.stop();                    // join 超时：线程还卡在 open 里
        assertEquals(OutputStatus.State.OFF, out.status().state());
        release.countDown();           // 旧线程的 open 现在才成功
        waitFor(() -> count("close") >= 1);   // 旧线程收尾完毕
        Thread.sleep(50);
        assertEquals(OutputStatus.State.OFF, out.status().state(), "stale thread must not report OK");
    }

    @Test void fatalErrorGivesUpUntilDeviceChanges() throws Exception {
        onOpen.put("A", () -> { throw new RemoteMixOutput.FatalOutputException("no ext"); });
        out.start("A");
        waitFor(() -> out.status().state() == OutputStatus.State.GAVE_UP);
        waitFor(() -> !out.running());
        assertEquals("no ext", out.status().get().reason());
        out.start("A");
        Thread.sleep(100);
        assertEquals(1, count("open:A"), "gave up: same device is not retried");
        out.start("B");
        waitFor(() -> count("open:B") == 1);
        waitFor(() -> out.status().state() == OutputStatus.State.OK);
    }

    @Test void deviceChangeDuringFatalPathDoesNotCommitStaleGiveUp() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        onOpen.put("A", () -> {
            entered.countDown();
            try { release.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            throw new RemoteMixOutput.FatalOutputException("no ext");
        });
        out.start("A");
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        out.start("B");          // 线程还卡在 A 的致命错误路径里时换了设备
        release.countDown();
        waitFor(() -> count("open:B") == 1);
        waitFor(() -> out.status().state() == OutputStatus.State.OK);
        assertTrue(out.running(), "stale give-up for A must not stop the thread");
        Thread.sleep(100);
        assertEquals(OutputStatus.State.OK, out.status().state());
    }

    @Test void transientFailureRetriesWithoutGivingUp() throws Exception {
        onOpen.put("A", () -> { throw new IllegalStateException("OpenAL context creation failed"); });
        out.start("A");
        waitFor(() -> out.status().state() == OutputStatus.State.RETRYING);
        assertTrue(out.running());
        assertEquals("OpenAL context creation failed", out.status().get().reason());
        out.start("B");          // 换设备：不等退避，立刻重试
        waitFor(() -> out.status().state() == OutputStatus.State.OK);
    }
}
