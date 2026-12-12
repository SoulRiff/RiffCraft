package dev.riffcraft.jam.play;

import com.sun.management.ThreadMXBean;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.clock.ClockSync;
import dev.riffcraft.jam.codec.OpusCodec;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.net.SongPayloads.TrackDataBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackDataChunk;
import dev.riffcraft.jam.net.SongPayloads.TrackRequest;
import dev.riffcraft.jam.record.Metronome;
import dev.riffcraft.jam.song.OpusTrackFile;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TimelineFrame;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SongPlaybackTest {
    private static final long MS = 1_000_000L;
    private static final long BASE = 3_000_000_000_000L;
    private static final long OFFSET = 1234 * MS;          // 服务器时钟 = 本机 + 1234 ms
    private static final int BLOCK = 480;
    private static final BlockPos DESK = new BlockPos(10, 64, -20);
    private static final UUID LEADER = UUID.randomUUID();

    // ---------------- 夹具

    /** 零延迟喂 5 个样本：同步后偏移精确。 */
    private static ClockSync syncedClock() {
        ClockSync s = new ClockSync();
        for (int i = 0; i < 5; i++) {
            long t = BASE + i * 200 * MS;
            s.onPong(t, Math.floorDiv(t + OFFSET, MS), t);
        }
        assertTrue(s.synced());
        return s;
    }

    private static final class FakeNanos implements java.util.function.LongSupplier {
        long now = BASE;
        @Override public long getAsLong() { return now; }
        long serverMs() { return Math.floorDiv(now + OFFSET, MS); }
    }

    private static String sha(int n) { return String.format("%064x", n); }

    private static TrackMeta meta(UUID id, String sha, float volume, boolean muted, boolean solo) {
        return meta(id, sha, volume, muted, solo, new Vec3(0, 0, -3));
    }

    private static TrackMeta meta(UUID id, String sha, float volume, boolean muted, boolean solo, Vec3 offset) {
        return new TrackMeta(id, UUID.randomUUID(), "p", sha, 100, 96_000, volume, muted, solo, offset, 25f,
                "", 0, -1, true, new byte[0], "", false);
    }

    /** 120 BPM、1 小节：一个 loop = 96000 样本（2 秒）。 */
    private static Song song(UUID id, long startedAt, List<TrackMeta> tracks) {
        return new Song(id, "s", 120, 1, true, LEADER, Set.of(LEADER), tracks, startedAt);
    }

    private static TrackCache.Decoded constant(String sha, float v, int samples) {
        float[] pcm = new float[samples];
        java.util.Arrays.fill(pcm, v);
        return new TrackCache.Decoded(sha, 0, pcm, List.of(new TimelineFrame(0, true, (byte) 5, 0.3f, 10f, 0f, 10f, Vec3.ZERO)),
                new byte[]{1, 2, 3}, "tex");
    }

    /** 一台录音台的回放，听者站在录音台上（距离 2.5 格，投影增益 1）。 */
    private static final class Rig {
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

        /** 混一块并把时钟推进同样长。 */
        void block() {
            bus.mix(out, BLOCK);
            clk.now += 10 * MS;
        }

        float[] of(UUID track) { return last.get(pb.source(track)); }

        boolean has(UUID track) { return Boolean.TRUE.equals(had.get(pb.source(track))); }
    }

    // ---------------- 增益：独奏 / 静音

    @Test void soloSilencesOthers() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false), meta(b, sha(2), 1f, false, false)));
        r.pb.update(s);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        r.pb.attach(b, constant(sha(2), 0.25f, 96_000));
        assertEquals(0.5f, r.pb.trackSample(a, 100), 1e-6);
        assertEquals(0.25f, r.pb.trackSample(b, 100), 1e-6);
        for (int i = 0; i < 3; i++) r.block();
        assertEquals(0.25f, r.of(b)[BLOCK - 1], 1e-6);

        r.pb.update(s.withTracks(List.of(meta(a, sha(1), 1f, false, true), meta(b, sha(2), 1f, false, false))));
        assertEquals(0.5f, r.pb.trackSample(a, 100), 1e-6, "soloed track keeps playing");
        assertEquals(0f, r.pb.trackSample(b, 100), 0f, "others are silenced");
        r.block();   // 下一块里就生效：5 ms 过渡后归零
        float[] bb = r.of(b);
        assertTrue(bb[0] > 0.2f, "ramp starts from the old gain, no click");
        for (int i = SongPlayback.RAMP_SAMPLES; i < BLOCK; i++) assertEquals(0f, bb[i], 0f, "silent after the ramp at " + i);
        for (int i = 0; i < BLOCK; i++) assertEquals(0.5f, r.of(a)[i], 1e-6);
        r.block();
        assertFalse(r.has(b), "fully silent block reports no sound");
    }

    @Test void muteSilences() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        r.block();
        r.pb.update(s.withTracks(List.of(meta(a, sha(1), 1f, true, false))));
        assertEquals(0f, r.pb.trackSample(a, 100), 0f);
        r.block();
        float[] x = r.of(a);
        // 至少 5 ms 的线性过渡：每个样本最多降 0.5/240，第 239 个样本之后为 0
        float prev = 0.5f;
        for (int i = 0; i < SongPlayback.RAMP_SAMPLES; i++) {
            assertTrue(prev - x[i] <= 0.5f / SongPlayback.RAMP_SAMPLES + 1e-6, "step too large at " + i);
            assertTrue(x[i] <= prev + 1e-7);
            prev = x[i];
        }
        assertTrue(x[SongPlayback.RAMP_SAMPLES / 2] > 0.1f, "still ramping at 2.5 ms");
        for (int i = SongPlayback.RAMP_SAMPLES; i < BLOCK; i++) assertEquals(0f, x[i], 0f);
        r.block();
        assertFalse(r.has(a));
        // 取消静音：同样渐入
        r.pb.update(s);
        r.block();
        assertTrue(r.of(a)[0] < 0.01f, "fades in");
        assertEquals(0.5f, r.of(a)[BLOCK - 1], 1e-6);
        // 音量
        r.pb.update(s.withTracks(List.of(meta(a, sha(1), 0.5f, false, false))));
        assertEquals(0.25f, r.pb.trackSample(a, 5), 1e-6);
        r.block();
        assertEquals(0.25f, r.of(a)[BLOCK - 1], 1e-6);
    }

    // ---------------- 播放状态：停、回到开头、预备拍

    @Test void stopSilencesImmediatelyAndRemovesFromBus() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        assertEquals(1, r.bus.sources().length);
        assertTrue(r.bus.hasProjectionSource());
        RemoteMix.MixSource src = r.pb.source(a);
        r.pb.update(s.withStartedAt(-1));
        assertEquals(0, r.bus.sources().length, "stopped songs do not hold the output device open");
        assertFalse(src.read(new float[BLOCK], BLOCK), "a read already in flight is silent too");
        // 停着时投影是空闲姿势
        List<SongPlayback.ProjectionState> ps = r.pb.projections(r.clk.serverMs());
        assertEquals(1, ps.size());
        assertFalse(ps.get(0).frame().playing());
    }

    @Test void rewindRestartsAtLoopZero() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        float[] ramp = new float[96_000];
        for (int i = 0; i < ramp.length; i++) ramp[i] = i / 96_000f;   // 样本值 = loop 位置
        Song s = song(r.pb.songId(), r.clk.serverMs() - 1000, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, ramp, List.of(), new byte[0], ""));
        r.block();
        assertEquals(48_000 / 96_000f, r.of(a)[0], 5e-4, "1 s into the loop");
        long now = r.clk.serverMs();
        r.pb.update(s.withStartedAt(now));   // REWIND：新的开始时刻 = 现在
        r.block();
        assertEquals(0f, r.of(a)[0], 5e-4, "back at loop position 0");
    }

    /** 录音预备拍：服务器把开始时刻定在将来，已有音轨等到 0 才出声（录音者对着它们叠录）。 */
    @Test void countInStaysSilentUntilStart() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        long start = r.clk.serverMs() + 25;   // 2.5 块之后
        Song s = song(r.pb.songId(), start, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s);
        r.pb.attach(a, constant(sha(1), 0.5f, 96_000));
        r.block();
        assertFalse(r.has(a));
        r.block();
        assertFalse(r.has(a));
        r.block();   // 这一块的一半在开始前
        assertTrue(r.has(a));
        float[] x = r.of(a);
        // 这一块开头距开始时刻约 5 ms（240 样本；ClockSync 的毫秒取整补偿让它差不到 1 ms）
        long blockStartNanos = r.clk.now - 10 * MS;
        int expect = (int) Math.round((start * MS - r.sync.serverNowNanos(blockStartNanos)) * 48_000.0 / 1e9);
        assertTrue(expect > 200 && expect < 280, "expect " + expect);
        for (int i = 0; i < expect - 1; i++) assertEquals(0f, x[i], 0f, "silent before the start at " + i);
        for (int i = expect + 1; i < BLOCK; i++) assertEquals(0.5f, x[i], 1e-6, "sounding from the start at " + i);
        assertFalse(r.pb.projections(start - 1).get(0).frame().playing(), "idle pose before the start");
        assertTrue(r.pb.projections(start + 10).get(0).frame().playing());
    }

    // ---------------- 时钟

    /** 同一 loop 位置：声音的起音和时间线里 playing 变 true 的时刻差 < 1 帧（50 ms）。 */
    @Test void audioAndTimelineShareClock() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID();
        int onset = 24_000 + 1234;   // 不在块边界上
        float[] pcm = new float[96_000];
        for (int i = onset; i < pcm.length; i++) pcm[i] = 0.5f;
        List<TimelineFrame> tl = new ArrayList<>();
        // 20 Hz 时间线：每 2400 样本一帧，起音之后的帧 playing = true
        for (int p = 0; p < 96_000; p += 2400) tl.add(new TimelineFrame(p, p >= onset, (byte) 0, 0f, 0f, 0f, 0f, Vec3.ZERO));
        long start = r.clk.serverMs() + 7;
        Song s = song(r.pb.songId(), start, List.of(meta(a, sha(1), 1f, false, false)));
        r.pb.update(s);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, pcm, tl, new byte[0], ""));
        double audioMs = -1, poseMs = -1;
        for (int i = 0; i < 200 && (audioMs < 0 || poseMs < 0); i++) {
            long nowNanos = r.clk.now;
            if (poseMs < 0 && r.pb.projections(r.clk.serverMs()).get(0).frame().playing()) poseMs = (nowNanos - BASE) / 1e6;
            r.block();
            if (audioMs < 0 && r.has(a)) {
                float[] x = r.of(a);
                for (int k = 0; k < BLOCK; k++) if (x[k] != 0f) { audioMs = (nowNanos - BASE) / 1e6 + k / 48.0; break; }
            }
        }
        assertTrue(audioMs > 0 && poseMs > 0, "both happen: audio " + audioMs + " pose " + poseMs);
        assertEquals(audioMs, poseMs, 50.0, "audio onset and timeline playing=true within one 20 Hz frame");
    }

    /**
     * 共享时钟：音轨（起音在 loop 0）和节拍器（第 1 拍）都按总线的块服务器时刻定位。输出线程的调用时刻随机晚 0～8 ms、
     * 一次随机写 480 或 1440 帧；音轨从一开始就在放，节拍器 4 秒后才开（两者在不同的块上锚定），
     * 节拍器第 1 拍和音轨第 3 轮的起音仍然相差不超过 1 个样本。
     */
    @Test void trackOnsetAlignsWithMetronomeBeatOneUnderJitter() {
        for (long seed = 1; seed <= 4; seed++) {
            java.util.Random rnd = new java.util.Random(seed);
            Rig r = new Rig();
            r.bus.setSourceTap(null);
            long[] stream = {0}, chunkStart = {0};
            r.bus.add(new RemoteMix.MixSource() {   // 排在最前：记下每块在总线输出流里的起点
                @Override public boolean read(float[] block, int frames) {
                    chunkStart[0] = stream[0];
                    stream[0] += frames;
                    return false;
                }
                @Override public Vec3 position() { return null; }
            });
            UUID a = UUID.randomUUID();
            float[] pcm = new float[96_000];
            for (int i = 0; i < 2000; i++) pcm[i] = 0.5f;   // 起音在 loop 0
            long start = r.clk.serverMs() + 100 + seed * 7;
            r.pb.update(song(r.pb.songId(), start, List.of(meta(a, sha(1), 1f, false, false))));
            r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, pcm, List.of(), new byte[0], ""));
            RemoteMix.MixSource track = r.pb.source(a);
            Metronome m = new Metronome(r.bus::chunkServerNanos, r.bus::blockLeadMicros);
            List<Long> trackOnsets = new ArrayList<>();
            long[] click = {-1};
            float[] prevTrack = {0f};
            r.bus.setSourceTap((src, block, frames, has) -> {
                if (src == track) {
                    for (int k = 0; k < frames; k++) {
                        float v = has ? block[k] : 0f;
                        if (v != 0f && prevTrack[0] == 0f) trackOnsets.add(chunkStart[0] + k);
                        prevTrack[0] = v;
                    }
                } else if (src == m && has && click[0] < 0) {
                    // 咔嗒第 0 个样本是 sin(0) = 0，第一个非零样本在拍点后 1 个样本
                    for (int k = 0; k < frames; k++) if (block[k] != 0f) { click[0] = chunkStart[0] + k - 1; break; }
                }
            });
            float[] out = new float[2 * 1440];
            long mixed = 0;
            boolean started = false;
            while (click[0] < 0 && mixed < 48_000 * 12) {
                if (!started && mixed >= 48_000 * 3) {   // 主线程在两次 mix 之间开节拍器：第 3 轮（start + 2 个 loop）
                    m.start(new Metronome.Schedule(start + 2 * 2000, 60.0 * 48_000 / 120, 0, 4));
                    r.bus.add(m);
                    started = true;
                }
                int n = rnd.nextBoolean() ? 480 : 1440;
                r.clk.now = BASE + mixed * 1_000_000_000L / 48_000 + (long) (rnd.nextDouble() * 8 * MS);
                r.bus.mix(out, n);
                mixed += n;
            }
            assertTrue(click[0] >= 0, "click sounded");
            long nearest = Long.MAX_VALUE;
            for (long t : trackOnsets) if (Math.abs(t - click[0]) < Math.abs(nearest)) nearest = t - click[0];
            assertTrue(trackOnsets.size() >= 3, "track looped: " + trackOnsets);
            assertTrue(Math.abs(nearest) <= 1, "seed " + seed + ": click " + click[0] + " vs track onsets " + trackOnsets);
        }
    }

    @Test void readAllocatesZero() {
        ThreadMXBean mx = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(mx.isThreadAllocatedMemorySupported());
        mx.setThreadAllocatedMemoryEnabled(true);
        long tid = Thread.currentThread().getId();
        Rig r = new Rig();
        r.bus.setSourceTap(null);
        List<TrackMeta> metas = new ArrayList<>();
        for (int i = 0; i < 8; i++) metas.add(meta(UUID.randomUUID(), sha(i + 1), 0.8f, i == 3, false));
        Song s = song(r.pb.songId(), r.clk.serverMs() - 500, metas);
        r.pb.update(s);
        for (int i = 0; i < 8; i++) r.pb.attach(metas.get(i).id(), constant(sha(i + 1), 0.1f, 96_000));
        RemoteMix.MixSource src = r.pb.source(metas.get(0).id());
        float[] block = new float[BLOCK];
        for (int i = 0; i < 20_000; i++) { r.bus.mix(r.out, BLOCK); src.read(block, BLOCK); r.clk.now += 10 * MS; }
        long before = mx.getThreadAllocatedBytes(tid);
        for (int i = 0; i < 20_000; i++) { r.bus.mix(r.out, BLOCK); src.read(block, BLOCK); r.clk.now += 10 * MS; }
        long used = mx.getThreadAllocatedBytes(tid) - before;
        assertTrue(used <= 1024, "allocated " + used + " bytes");
    }

    // ---------------- 投影

    /** 投影站在录音者录音时站的地方：录音台底面中心 + TrackMeta.offset，再加上时间线帧里的移动；声音在 录音台 + offset 处。 */
    @Test void projectionStandsWhereRecorderStood() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Vec3 offA = new Vec3(1.5, 0, -2.25), offB = new Vec3(-3, 0.5, 1);
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false, offA),
                meta(b, sha(2), 1f, false, false, offB)));
        r.pb.update(s);
        Vec3 frameMove = new Vec3(0.25, 0, -0.125);
        r.pb.attach(a, new TrackCache.Decoded(sha(1), 0, new float[96_000],
                List.of(new TimelineFrame(0, true, (byte) 0, 0f, 30f, 5f, 28f, frameMove)), new byte[0], ""));
        r.pb.attach(b, constant(sha(2), 0.5f, 96_000));
        Vec3 desk = new Vec3(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 0.5);
        List<SongPlayback.ProjectionState> ps = r.pb.projections(r.clk.serverMs());
        assertEquals(2, ps.size());
        assertEquals(desk.add(offA).add(frameMove), ps.get(0).worldPos(), "desk + meta offset + frame movement");
        assertEquals(desk.add(offB), ps.get(1).worldPos());
        assertEquals(desk.add(offA), r.pb.source(a).position(), "audio at the recorder's spot");
        assertEquals(desk.add(offB), r.pb.source(b).position());
        assertEquals(25f, ps.get(0).meta().yaw(), 0f, "yaw from the track meta");
        assertEquals(30f, ps.get(0).frame().yaw(), 0f, "and per-frame yaw from the timeline");
        // 停着：空闲姿势，站在录音台 + offset（不含帧移动）
        r.pb.update(s.withStartedAt(-1));
        assertEquals(desk.add(offA).add(frameMove), r.pb.projections(r.clk.serverMs()).get(0).worldPos(),
                "idle pose keeps the first frame's position");
    }

    @Test void projectionsCarrySkinAndFrame() {
        Rig r = new Rig();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Song s = song(r.pb.songId(), r.clk.serverMs() - 100, List.of(meta(a, sha(1), 1f, false, false), meta(b, sha(2), 1f, false, false)));
        r.pb.update(s);
        r.pb.attach(b, constant(sha(2), 0.5f, 96_000));
        assertFalse(r.pb.attach(a, constant(sha(9), 0.5f, 96_000)), "wrong hash is not attached");
        List<SongPlayback.ProjectionState> ps = r.pb.projections(r.clk.serverMs());
        assertEquals(1, ps.size(), "only tracks whose data is present");
        SongPlayback.ProjectionState p = ps.get(0);
        assertEquals(b, p.meta().id());
        assertArrayEquals(new byte[]{1, 2, 3}, p.meta().skinPng(), "skin from TrackDataBegin is kept for rendering");
        assertEquals("tex", p.meta().skinTextures());
        assertTrue(p.frame().playing());
    }

    // ---------------- 下载与生命周期（SongPlaybacks）

    /** 总管 + 收集发出去的包；解码同步执行。 */
    private static final class Mgr {
        final FakeNanos clk = new FakeNanos();
        final ClockSync sync = syncedClock();
        final RemoteMix.Bus bus = new RemoteMix.Bus(BLOCK);
        final TrackCache cache = new TrackCache(TrackCache.DEFAULT_CAP_BYTES);
        final List<CustomPacketPayload> sent = new ArrayList<>();
        final SongPlaybacks m = new SongPlaybacks(sent::add, Runnable::run, cache, sync, bus);
        final Object level = new Object();
        long nowMs = 1_000_000;

        void tick(Vec3 player, SongState... states) { m.tick(nowMs, level, player, List.of(states)); }

        List<UUID> requested() {
            List<UUID> out = new ArrayList<>();
            for (CustomPacketPayload p : sent) if (p instanceof TrackRequest r) out.add(r.trackId());
            return out;
        }
    }

    private static final Vec3 NEAR = new Vec3(DESK.getX() + 0.5, DESK.getY(), DESK.getZ() + 10.5);

    private static SongState state(Song s) { return new SongState(DESK, s, null, RecPhase.IDLE, -1); }

    @Test void requestsOnlyMissingTracks() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID();
        List<TrackMeta> ts = new ArrayList<>();
        for (int i = 0; i < 4; i++) ts.add(meta(UUID.randomUUID(), sha(i + 1), 1f, false, false));
        g.cache.put(song, constant(sha(1), 0.5f, 96_000));   // 第 1 条已经在缓存里
        SongState st = state(song(song, 5, ts));
        g.tick(NEAR, st);
        assertEquals(List.of(ts.get(1).id(), ts.get(2).id()), g.requested(), "cached track not requested; at most 2 at once");
        assertEquals(0.5f, g.m.get(DESK).trackSample(ts.get(0).id(), 10), 1e-6, "cached track attached without download");
        g.nowMs += 50;
        g.tick(NEAR, st);
        assertEquals(2, g.requested().size(), "no duplicate requests while in flight");
        // 一条下载完成后，空出的名额给第 4 条
        Transfer x = Transfer.make(ts.get(1), 440);
        TrackMeta t1 = meta(ts.get(1).id(), x.sha, 1f, false, false);
        ts.set(1, t1);
        st = state(song(song, 5, ts));
        g.m.clear();
        g.sent.clear();
        g.tick(NEAR, st);
        assertEquals(List.of(ts.get(1).id(), ts.get(2).id()), g.requested());
        x.deliver(g.m, song, t1.id(), g.nowMs);
        g.nowMs += 50;
        g.tick(NEAR, st);
        assertEquals(List.of(ts.get(1).id(), ts.get(2).id(), ts.get(3).id()), g.requested());
        assertNotEquals(0f, maxAbs(g.m.get(DESK), t1.id()), "downloaded track decoded and attached");
    }

    private static float maxAbs(SongPlayback pb, UUID track) {
        float m = 0;
        for (int i = 0; i < 96_000; i += 7) m = Math.max(m, Math.abs(pb.trackSample(track, i)));
        return m;
    }

    /** 一条真实的传输数据：Opus 编码的正弦 ++ 时间线。 */
    private record Transfer(byte[] bytes, int timelineLength, String sha) {
        static Transfer make(TrackMeta m, double hz) {
            OpusCodec.Encoder enc = OpusCodec.encoder(96_000);
            List<byte[]> frames = new ArrayList<>();
            float[] pcm = new float[OpusCodec.FRAME];
            byte[] out = new byte[OpusCodec.MAX_PACKET];
            for (int f = 0; f < 96_000 / OpusCodec.FRAME; f++) {
                for (int i = 0; i < pcm.length; i++) pcm[i] = (float) (0.4 * Math.sin(2 * Math.PI * hz * (f * pcm.length + i) / 48_000));
                int n = enc.encode(pcm, out);
                frames.add(java.util.Arrays.copyOf(out, n));
            }
            byte[] opus = new OpusTrackFile(0, frames).encode();
            byte[] tl = Timeline.encode(List.of(new TimelineFrame(0, true, (byte) 3, 0f, 0f, 0f, 0f, Vec3.ZERO)));
            byte[] all = new byte[opus.length + tl.length];
            System.arraycopy(opus, 0, all, 0, opus.length);
            System.arraycopy(tl, 0, all, opus.length, tl.length);
            return new Transfer(all, tl.length, ChunkAssembler.sha256Hex(all));
        }

        List<byte[]> chunks() { return SongPayloads.split(bytes, SongPayloads.CHUNK_BYTES); }

        TrackDataBegin begin(UUID song, UUID track, String claimedSha) {
            return new TrackDataBegin(song, track, bytes.length, chunks().size(), claimedSha, timelineLength,
                    new byte[]{9, 8}, "skin");
        }

        void deliver(SongPlaybacks m, UUID song, UUID track, long now) {
            m.onDataBegin(begin(song, track, sha), now);
            List<byte[]> c = chunks();
            for (int i = 0; i < c.size(); i++) m.onDataChunk(new TrackDataChunk(track, i, c.get(i)), now);
        }
    }

    @Test void downloadedTrackKeepsSkinAndPlays() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        TrackMeta t = meta(id, x.sha, 1f, false, false);
        SongState st = state(song(song, g.clk.serverMs() - 100, List.of(t)));
        g.tick(NEAR, st);
        x.deliver(g.m, song, id, g.nowMs);
        g.tick(NEAR, st);
        SongPlayback pb = g.m.get(DESK);
        List<SongPlayback.ProjectionState> ps = pb.projections(g.clk.serverMs());
        assertEquals(1, ps.size());
        assertArrayEquals(new byte[]{9, 8}, ps.get(0).meta().skinPng());
        assertEquals("skin", ps.get(0).meta().skinTextures());
        assertTrue(maxAbs(pb, id) > 0.2f, "decoded sine is audible");
        assertNotNull(g.cache.get(song, x.sha), "decoded PCM cached under song + sha");
        assertEquals(1, g.bus.sources().length);
    }

    @Test void shaMismatchIsRejected() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        TrackMeta t = meta(id, x.sha, 1f, false, false);
        SongState st = state(song(song, 5, List.of(t)));
        g.tick(NEAR, st);
        assertEquals(1, g.requested().size());
        // 1) 服务器自报的哈希和 SongState 里的不一致：整条丢掉
        g.m.onDataBegin(x.begin(song, id, sha(77)), g.nowMs);
        assertEquals(0, g.m.inFlight());
        // 2) 自报一致、但数据被改过：拼完后按元数据的哈希校验失败，丢掉
        g.nowMs += SongPlaybacks.RETRY_AFTER_MS + 1;
        g.tick(NEAR, st);
        assertEquals(2, g.requested().size(), "retried after the server's duplicate window");
        g.m.onDataBegin(x.begin(song, id, x.sha), g.nowMs);
        List<byte[]> c = x.chunks();
        for (int i = 0; i < c.size(); i++) {
            byte[] d = c.get(i).clone();
            if (i == 0) d[20] ^= 1;
            g.m.onDataChunk(new TrackDataChunk(id, i, d), g.nowMs);
        }
        g.tick(NEAR, st);
        assertEquals(0f, maxAbs(g.m.get(DESK), id), 0f, "nothing attached");
        assertNull(g.cache.get(song, x.sha));
        assertEquals(0, g.m.inFlight());
        assertEquals(2, g.requested().size(), "no immediate retry");
        // 没请求过的音轨的数据不收
        g.m.onDataBegin(x.begin(song, UUID.randomUUID(), x.sha), g.nowMs);
        assertEquals(0, g.m.inFlight());
    }

    @Test void retriesAfterTimeout() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        SongState st = state(song(song, 5, List.of(meta(id, sha(1), 1f, false, false))));
        g.tick(NEAR, st);
        assertEquals(1, g.requested().size());
        g.nowMs += SongPlaybacks.RETRY_AFTER_MS + 1;   // 过了重复窗口、但还在等
        g.tick(NEAR, st);
        assertEquals(1, g.requested().size(), "still waiting: no second request");
        long t0 = 1_000_000;
        g.nowMs = t0 + SongPlaybacks.TIMEOUT_MS;   // 超时：放弃并重试（已超过 10 秒）
        g.tick(NEAR, st);
        assertEquals(2, g.requested().size());
        assertTrue(SongPlaybacks.TIMEOUT_MS > SongPlaybacks.RETRY_AFTER_MS && SongPlaybacks.RETRY_AFTER_MS > 10_000);
        // 有进展（收到 Begin / 分块）就不算超时
        Transfer x = Transfer.make(meta(id, sha(1), 1f, false, false), 440);
        UUID id2 = UUID.randomUUID();
        Mgr h = new Mgr();
        TrackMeta t2 = meta(id2, x.sha, 1f, false, false);
        SongState st2 = state(song(song, 5, List.of(t2)));
        h.tick(NEAR, st2);
        h.nowMs += SongPlaybacks.TIMEOUT_MS - 1000;
        h.m.onDataBegin(x.begin(song, id2, x.sha), h.nowMs);
        h.nowMs += 2000;
        h.tick(NEAR, st2);
        assertEquals(1, h.m.inFlight(), "progress resets the timeout");
        assertEquals(1, h.requested().size());
    }

    @Test void destroyedWhenDeskRemovedOrStale() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        g.cache.put(song, constant(sha(1), 0.5f, 96_000));
        SongState st = state(song(song, g.clk.serverMs(), List.of(meta(id, sha(1), 1f, false, false))));
        g.tick(NEAR, st);
        assertNotNull(g.m.get(DESK));
        assertEquals(1, g.bus.sources().length);
        g.m.onRemoved(DESK);   // SongRemoved
        assertNull(g.m.get(DESK));
        assertEquals(0, g.bus.sources().length, "sources removed");
        g.tick(NEAR, st);
        assertNotNull(g.m.get(DESK));
        g.tick(NEAR);          // DeskStates 把过期条目清掉了
        assertNull(g.m.get(DESK));
        assertEquals(0, g.bus.sources().length);
        g.tick(NEAR, st);
        g.m.tick(g.nowMs, new Object(), NEAR, List.of());   // 换世界
        assertNull(g.m.get(DESK));
        assertEquals(0, g.bus.sources().length);
        g.m.tick(g.nowMs, g.level, NEAR, List.of(st));
        g.m.clear();           // 退出
        assertNull(g.m.get(DESK));
        assertEquals(0, g.bus.sources().length);
        assertEquals(0, g.requested().size(), "everything came from the cache");
    }

    @Test void distanceHysteresis() {
        Mgr g = new Mgr();
        UUID song = UUID.randomUUID(), id = UUID.randomUUID();
        g.cache.put(song, constant(sha(1), 0.5f, 96_000));
        SongState st = state(song(song, g.clk.serverMs(), List.of(meta(id, sha(1), 1f, false, false))));
        Vec3 c = DESK.getCenter();
        g.tick(c.add(0, 0, 65), st);
        assertNull(g.m.get(DESK), "not created beyond 64");
        g.tick(c.add(0, 0, 63), st);
        assertNotNull(g.m.get(DESK));
        g.tick(c.add(0, 0, 70), st);
        assertNotNull(g.m.get(DESK), "kept inside the hysteresis band");
        g.tick(c.add(0, 0, 73), st);
        assertNull(g.m.get(DESK), "destroyed beyond 72");
        assertEquals(0, g.bus.sources().length);
        g.tick(c.add(0, 0, 60), st);
        assertNotNull(g.m.get(DESK), "walking back in reuses the cache");
        assertEquals(0, g.requested().size());
        assertEquals(1, g.bus.sources().length);
    }

    @Test void newSongAtSamePosRecreatesPlayback() {
        Mgr g = new Mgr();
        SongState a = state(song(UUID.randomUUID(), -1, List.of()));
        g.tick(NEAR, a);
        SongPlayback first = g.m.get(DESK);
        SongState b = state(song(UUID.randomUUID(), -1, List.of()));
        g.tick(NEAR, b);
        assertNotSame(first, g.m.get(DESK));
        assertEquals(b.song().id(), g.m.get(DESK).songId());
    }
}
