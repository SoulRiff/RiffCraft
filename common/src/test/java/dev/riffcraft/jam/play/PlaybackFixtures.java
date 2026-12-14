package dev.riffcraft.jam.play;

import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.clock.ClockSync;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.net.SongPayloads.TrackRequest;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.TimelineFrame;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回放测试共用的假时钟、假总线和总管夹具（{@link SongPlaybackTest}、{@link SongPlaybacksTest}）：
 * 服务器时钟 = 本机 + 1234 ms，同步好的 {@link ClockSync}；单台回放的 {@link Rig}；带假发送和同步解码的 {@link Mgr}。
 */
final class PlaybackFixtures {
    private PlaybackFixtures() {}

    static final long MS = 1_000_000L;
    static final long BASE = 3_000_000_000_000L;
    static final long OFFSET = 1234 * MS;          // 服务器时钟 = 本机 + 1234 ms
    static final int BLOCK = 480;
    static final BlockPos DESK = new BlockPos(10, 64, -20);
    static final UUID LEADER = UUID.randomUUID();

    // ---------------- 夹具

    /** 零延迟喂 5 个样本：同步后偏移精确。 */
    static ClockSync syncedClock() {
        ClockSync s = new ClockSync();
        for (int i = 0; i < 5; i++) {
            long t = BASE + i * 200 * MS;
            s.onPong(t, Math.floorDiv(t + OFFSET, MS), t);
        }
        assertTrue(s.synced());
        return s;
    }

    static final class FakeNanos implements java.util.function.LongSupplier {
        long now = BASE;
        @Override public long getAsLong() { return now; }
        long serverMs() { return Math.floorDiv(now + OFFSET, MS); }
    }

    static String sha(int n) { return String.format("%064x", n); }

    static TrackMeta meta(UUID id, String sha, float volume, boolean muted, boolean solo) {
        return meta(id, sha, volume, muted, solo, new Vec3(0, 0, -3));
    }

    static TrackMeta meta(UUID id, String sha, float volume, boolean muted, boolean solo, Vec3 offset) {
        return new TrackMeta(id, UUID.randomUUID(), "p", sha, 100, 96_000, volume, muted, solo, offset, 25f,
                "", 0, -1, true, new byte[0], "", false);
    }

    /** 120 BPM、1 小节：一个 loop = 96000 样本（2 秒）。 */
    static Song song(UUID id, long startedAt, List<TrackMeta> tracks) {
        return new Song(id, "s", 120, 1, true, LEADER, Set.of(LEADER), tracks, startedAt);
    }

    static TrackCache.Decoded constant(String sha, float v, int samples) {
        float[] pcm = new float[samples];
        java.util.Arrays.fill(pcm, v);
        return new TrackCache.Decoded(sha, 0, pcm, List.of(new TimelineFrame(0, true, (byte) 5, 0.3f, 10f, 0f, 10f, Vec3.ZERO)),
                new byte[]{1, 2, 3}, "tex");
    }

    /** 一台录音台的回放，听者站在录音台上（距离 2.5 格，投影增益 1）。 */
    static final class Rig {
        final FakeNanos clk = new FakeNanos();
        final ClockSync sync = syncedClock();
        final RemoteMix.Bus bus = new RemoteMix.Bus(BLOCK);
        final SongPlayback pb = new SongPlayback(DESK, UUID.randomUUID(), sync, bus);
        final Map<RemoteMix.MixSource, float[]> last = new HashMap<>();
        final Map<RemoteMix.MixSource, Boolean> had = new HashMap<>();
        final float[] out = new float[2 * 4096];

        Rig() {
            bus.setListener(new RemoteMix.Listener(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 0.5, 0f, 0f, 0f, 1f));
            bus.setServerClock(() -> sync.serverNowNanos(clk.now));   // 共享时钟：每次 mix 读一次
            bus.setSourceTap((s, block, frames, has) -> {
                float[] copy = last.computeIfAbsent(s, k -> new float[4096]);
                System.arraycopy(block, 0, copy, 0, frames);
                had.put(s, has);
            });
        }

        /** 每块的出声提前量（微秒），−1 = 未知。 */
        long leadUs = -1;

        /** 混一块并把时钟推进同样长。 */
        void block() {
            bus.setBlockLeadMicros(leadUs);
            bus.mix(out, BLOCK);
            clk.now += 10 * MS;
        }

        float[] of(UUID track) { return last.get(pb.source(track)); }

        boolean has(UUID track) { return Boolean.TRUE.equals(had.get(pb.source(track))); }
    }

    /** 总管 + 收集发出去的包；解码同步执行。 */
    static final class Mgr {
        final FakeNanos clk = new FakeNanos();
        final ClockSync sync = syncedClock();
        final RemoteMix.Bus bus = new RemoteMix.Bus(BLOCK);
        final TrackCache cache = new TrackCache(TrackCache.DEFAULT_CAP_BYTES);
        final List<CustomPacketPayload> sent = new ArrayList<>();
        final SongPlaybacks m;
        final Object level = new Object();
        long nowMs = 1_000_000;

        Mgr() { this(Runnable::run); }

        Mgr(java.util.concurrent.Executor decoder) { m = new SongPlaybacks(sent::add, decoder, cache, sync, bus); }

        void tick(Vec3 player, SongState... states) { m.tick(nowMs, level, player, List.of(states)); }

        List<UUID> requested() {
            List<UUID> out = new ArrayList<>();
            for (CustomPacketPayload p : sent) if (p instanceof TrackRequest r) out.add(r.trackId());
            return out;
        }
    }

    static final Vec3 NEAR = new Vec3(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 10.5);

    static SongState state(Song s) { return new SongState(DESK, s, null, RecPhase.IDLE, -1); }
}
