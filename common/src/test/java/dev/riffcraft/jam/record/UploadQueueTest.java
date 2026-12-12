package dev.riffcraft.jam.record;

import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadChunk;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class UploadQueueTest {

    private static TrackUploadBegin begin(int total, int chunks) {
        return new TrackUploadBegin(BlockPos.ZERO, UUID.randomUUID(), total, chunks, "0".repeat(64), 48000, 0,
                Vec3.ZERO, 0f, "", 0, -1, true, new byte[0], "", false);
    }

    /** 开始包和块都算进服务器的 40 次 / 秒限速：客户端任何 1 秒窗口内都不超过 40 个（节拍不均、卡顿后补 tick 也一样）。 */
    @Test void pacingStaysUnder40PerSecond() {
        byte[] data = new byte[200 * 1000];
        List<byte[]> chunks = SongPayloads.split(data, SongPayloads.CHUNK_BYTES);
        List<Long> times = new ArrayList<>();
        long[] now = {0};
        UploadQueue q = new UploadQueue(p -> times.add(now[0]));
        q.start(begin(data.length, chunks.size()), chunks);
        Random rnd = new Random(7);
        while (!q.sentAll()) {
            // 大多 50 ms 一个 tick，偶尔卡顿后连着补好几个 tick（同一毫秒）
            now[0] += rnd.nextInt(10) == 0 ? 400 : 50;
            int burst = rnd.nextInt(10) == 0 ? 8 : 1;
            for (int i = 0; i < burst; i++) q.tick(now[0]);
            assertTrue(now[0] < 120_000);
        }
        assertEquals(chunks.size() + 1, times.size());
        for (int i = 0; i < times.size(); i++) {
            int inWindow = 0;
            for (int j = i; j < times.size() && times.get(j) - times.get(i) < 1000; j++) inWindow++;
            assertTrue(inWindow <= 40, "window at " + times.get(i) + " has " + inWindow);
            assertTrue(inWindow <= 1000 / UploadQueue.MIN_INTERVAL_MS + 1);
        }
    }

    @Test void sendsBeginThenChunksInOrderWithProgress() {
        byte[] data = new byte[70_000];
        List<byte[]> chunks = SongPayloads.split(data, SongPayloads.CHUNK_BYTES);
        List<CustomPacketPayload> sent = new ArrayList<>();
        UploadQueue q = new UploadQueue(sent::add);
        assertEquals(-1, q.progress());
        TrackUploadBegin b = begin(data.length, chunks.size());
        q.start(b, chunks);
        assertEquals(0, q.progress());
        long t = 1000;
        while (!q.sentAll()) { q.tick(t); t += 50; }
        assertEquals(1.0, q.progress());
        assertSame(b, sent.get(0));
        for (int i = 1; i < sent.size(); i++) assertEquals(i - 1, ((TrackUploadChunk) sent.get(i)).index());
    }

    @Test void dropStopsSending() {
        byte[] data = new byte[70_000];
        List<byte[]> chunks = SongPayloads.split(data, SongPayloads.CHUNK_BYTES);
        List<CustomPacketPayload> sent = new ArrayList<>();
        UploadQueue q = new UploadQueue(sent::add);
        q.start(begin(data.length, chunks.size()), chunks);
        q.tick(0);
        q.drop();
        assertFalse(q.active());
        assertEquals(-1, q.progress());
        for (long t = 0; t < 5000; t += 50) q.tick(t);
        assertEquals(1, sent.size());
    }
}
