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
}
