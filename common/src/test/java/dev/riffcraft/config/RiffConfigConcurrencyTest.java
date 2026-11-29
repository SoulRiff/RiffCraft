package dev.riffcraft.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class RiffConfigConcurrencyTest {
    @Test
    void getDuringSlowLoadWaitsAndReturnsFileValue(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("t.json"), "{\"a\": {\"n\": 42}}");
        CountDownLatch loadStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        RiffConfig cfg = new RiffConfig("t", () -> {
            loadStarted.countDown();
            try { release.await(); } catch (InterruptedException e) { throw new IllegalStateException(e); }
            return dir;
        });
        RiffConfig.Value<Integer> n = cfg.intRange("a", "n", 1, 0, 100);

        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(n::get);
        assertTrue(loadStarted.await(5, TimeUnit.SECONDS));
        CompletableFuture<Integer> second = CompletableFuture.supplyAsync(n::get);

        Thread.sleep(200);
        assertFalse(second.isDone(), "a reader must wait for the load, not see the default");
        release.countDown();
        assertEquals(42, first.get(5, TimeUnit.SECONDS));
        assertEquals(42, second.get(5, TimeUnit.SECONDS));
    }

    @Test
    void readersNeverSeeDefaultsWhileReloading(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("t.json"), "{\"a\": {\"n\": 42}}");
        RiffConfig cfg = new RiffConfig("t", () -> dir);
        RiffConfig.Value<Integer> n = cfg.intRange("a", "n", 1, 0, 100);
        assertEquals(42, n.get());

        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicInteger bad = new java.util.concurrent.atomic.AtomicInteger();
        Thread[] readers = new Thread[3];
        for (int i = 0; i < readers.length; i++) {
            readers[i] = new Thread(() -> {
                while (!stop.get()) if (n.get() != 42) bad.incrementAndGet();
            });
            readers[i].start();
        }
        long end = System.nanoTime() + 1_500_000_000L;
        while (System.nanoTime() < end) cfg.reload(() -> dir);
        stop.set(true);
        for (Thread t : readers) t.join(5000);
        assertEquals(0, bad.get(), "a reader saw reset defaults while the config claimed to be loaded");
    }
}
