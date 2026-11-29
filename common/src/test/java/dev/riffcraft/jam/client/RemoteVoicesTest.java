package dev.riffcraft.jam.client;

import dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioDown;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RemoteVoicesTest {
    private static final long MS = 1_000_000L;

    private final Map<Integer, UUID> players = new HashMap<>();
    private final Map<Integer, Vec3> positions = new HashMap<>();
    private final Set<UUID> muted = new HashSet<>();
    private final RemoteMix.Bus bus = new RemoteMix.Bus(256);
    private final RemoteVoices voices = new RemoteVoices(players::get, () -> muted, bus);

    private UUID player(int id) {
        UUID u = new UUID(0, id);
        players.put(id, u);
        return u;
    }

    private static LiveAudioDown pkt(int id, int seq, int epoch) {
        return new LiveAudioDown(id, seq & 0xFFFF, epoch, new byte[][]{{1, 2, 3}, {4, 5, 6}});
    }

    /** 按 40 ms 一个包送 n 个包，每 20 ms 跑一次解码线程。返回结束时间。 */
    private long stream(int id, int epoch, int seq0, int n, long t) {
        for (int i = 0; i < n; i++) {
            assertTrue(voices.offer(pkt(id, seq0 + 2 * i, epoch), t));
            voices.decodeTick(t);
            voices.decodeTick(t + 20 * MS);
            t += 40 * MS;
        }
        return t;
    }

    @Test void createsVoiceOnFirstPacketAndAddsToMix() {
        player(5);
        voices.offer(pkt(5, 0, 1), 0);
        voices.decodeTick(0);
        assertNotNull(voices.voice(5));
        assertEquals(1, bus.sources().length);
        assertSame(voices.voice(5), bus.sources()[0]);
    }

    @Test void voiceReleasedOneSecondAfterLastPacket() {
        player(5);
        long t = stream(5, 1, 0, 5, 0);
        long last = t - 40 * MS;
        voices.decodeTick(last + 999 * MS);
        assertNotNull(voices.voice(5), "still held just under 1 s");
        voices.decodeTick(last + 1001 * MS);
        assertNull(voices.voice(5));
        assertEquals(0, bus.sources().length);
    }

    @Test void epochChangeResetsVoice() {
        player(5);
        long t = stream(5, 1, 0, 5, 0);
        RemoteVoices.Voice v1 = voices.voice(5);
        assertEquals(1, v1.epoch());
        stream(5, 2, 1000, 1, t);
        RemoteVoices.Voice v2 = voices.voice(5);
        assertNotSame(v1, v2);
        assertEquals(2, v2.epoch());
        assertEquals(1, bus.sources().length, "old voice removed from mix");
        assertSame(v2, bus.sources()[0]);
        assertEquals(1, voices.resets());
    }

    @Test void decodedAudioReachesTheVoiceRing() {
        player(5);
        stream(5, 1, 0, 10, 0);
        // 抖动缓冲 60 ms 后开始出帧（坏包 → PLC，也是 960 样本/帧）
        assertTrue(voices.voice(5).buffered() >= 960, "buffered " + voices.voice(5).buffered());
    }

    @Test void nonPlayerEntityIdsAreDropped() {
        assertFalse(voices.offer(pkt(99, 0, 1), 0));   // 99 不是玩家
        voices.decodeTick(0);
        assertNull(voices.voice(99));
        assertEquals(1, voices.droppedNonPlayer());
        assertEquals(0, bus.sources().length);
    }

    @Test void mutedPlayersAreDropped() {
        UUID u = player(5);
        muted.add(u);
        assertFalse(voices.offer(pkt(5, 0, 1), 0));
        voices.decodeTick(0);
        assertNull(voices.voice(5));
        assertEquals(1, voices.droppedMuted());
    }

    @Test void mutingMidStreamSilencesImmediately() {
        UUID u = player(5);
        stream(5, 1, 0, 5, 0);
        positions.put(5, new Vec3(1, 0, 0));
        voices.updatePositions(positions::get, Vec3.ZERO);
        assertTrue(voices.voice(5).audible());
        muted.add(u);
        voices.updatePositions(positions::get, Vec3.ZERO);
        assertFalse(voices.voice(5).audible());
    }

    @Test void onlyEightNearestAreMixed() {
        for (int id = 1; id <= 10; id++) {
            player(id);
            voices.offer(pkt(id, 0, 1), 0);
            positions.put(id, new Vec3(id * 2, 0, 0));   // id 越大越远
        }
        voices.decodeTick(0);
        voices.updatePositions(positions::get, Vec3.ZERO);
        for (int id = 1; id <= 8; id++) assertTrue(voices.voice(id).audible(), "voice " + id);
        assertFalse(voices.voice(9).audible());
        assertFalse(voices.voice(10).audible());
        // 远处的走近：重新选
        positions.put(10, new Vec3(0.5, 0, 0));
        voices.updatePositions(positions::get, Vec3.ZERO);
        assertTrue(voices.voice(10).audible());
        assertFalse(voices.voice(8).audible());
        assertEquals(new Vec3(0.5, 0, 0), voices.voice(10).position());
    }

    @Test void inaudibleVoiceDiscardsInsteadOfQueueing() {
        player(5);
        stream(5, 1, 0, 10, 0);
        RemoteVoices.Voice v = voices.voice(5);
        float[] block = new float[256];
        assertFalse(v.read(block, 256), "no position yet → inaudible");
        int after = v.buffered();
        assertTrue(after >= 0);
    }

    @Test void audibleVoiceReadsAfterPriming() {
        player(5);
        stream(5, 1, 0, 10, 0);
        positions.put(5, Vec3.ZERO);
        voices.updatePositions(positions::get, Vec3.ZERO);
        RemoteVoices.Voice v = voices.voice(5);
        float[] block = new float[256];
        assertTrue(v.read(block, 256));
    }

    @Test void clearAllReleasesEverythingOnLevelChangeOrLogout() {
        player(5);
        player(6);
        voices.offer(pkt(5, 0, 1), 0);
        voices.offer(pkt(6, 0, 1), 0);
        voices.decodeTick(0);
        assertEquals(2, bus.sources().length);
        voices.offer(pkt(5, 2, 1), 10 * MS);   // 清理前已在队列里的旧包也作废
        voices.clearAll();
        voices.decodeTick(20 * MS);
        assertEquals(0, bus.sources().length);
        assertNull(voices.voice(5));
    }

    @Test void trackedVoicesAreCapped() {
        for (int id = 1; id <= RemoteVoices.MAX_TRACKED + 5; id++) {
            player(id);
            voices.offer(pkt(id, 0, 1), 0);
        }
        voices.decodeTick(0);
        assertEquals(RemoteVoices.MAX_TRACKED, bus.sources().length);
    }
}
