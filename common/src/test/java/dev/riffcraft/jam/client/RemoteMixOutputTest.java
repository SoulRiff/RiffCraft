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

    private final class Fake implements RemoteMixOutput.Device {
        private String name = "";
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
        out.stop();       // join 超时返回；标记还留着
        out.start("C");   // 新线程不能带着旧标记：打开一次就该一直开着
        try {
            waitFor(() -> count("open:C") >= 1);
            Thread.sleep(150);
            assertEquals(1, count("open:C"), "opened C more than once: " + events());
        } finally {
            release.countDown();
        }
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
