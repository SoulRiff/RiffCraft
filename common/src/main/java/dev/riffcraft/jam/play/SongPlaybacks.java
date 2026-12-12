package dev.riffcraft.jam.play;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.clock.ClockSync;
import dev.riffcraft.jam.codec.OpusCodec;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.net.SongPayloads.TrackDataBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackDataChunk;
import dev.riffcraft.jam.net.SongPayloads.TrackRequest;
import dev.riffcraft.jam.song.OpusTrackFile;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TimelineFrame;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * 客户端：所有录音台回放的总管（只在客户端主线程用）。
 * <ul>
 * <li><b>生命周期</b>：状态已知且在 {@value #CREATE_RANGE} 格内的录音台建一个 {@link SongPlayback}；
 *     录音台被拆（{@link #onRemoved}）、状态过期被清掉（不在传入的状态里了）、换世界 / 退出（{@link #clear}）、
 *     走出 {@value #DESTROY_RANGE} 格（滞回，免得在边界上反复建拆）时销毁。解码数据留在 {@link TrackCache}。</li>
 * <li><b>下载</b>：只请求回放缺、缓存里也没有的音轨；同时最多 {@value #MAX_CONCURRENT} 个请求；
 *     失败（哈希不符、数据被拒、解码失败）或 {@value #TIMEOUT_MS} ms 没有进展时放弃，
 *     距上次请求超过 {@value #RETRY_AFTER_MS} ms（服务器的重复请求窗口是 10 秒）才重试。</li>
 * <li><b>解码</b>：收齐、校验 sha256（和 SongState 里的 TrackMeta 比，不信 TrackDataBegin 自报的）后，
 *     交给后台线程整轨解码成单声道 float PCM；结果经无锁队列交回主线程，放进缓存、装进回放。</li>
 * </ul>
 */
public final class SongPlaybacks {
    public static final double CREATE_RANGE = 64;
    public static final double DESTROY_RANGE = 72;
    public static final int MAX_CONCURRENT = 2;
    /** 比服务器的重复请求窗口（10 秒）多留半秒，免得两边计时的误差让重试正好被当成重复。 */
    public static final long RETRY_AFTER_MS = 10_500;
    /** 请求后（或最后一块到达后）这么久没有新数据就算超时。 */
    public static final long TIMEOUT_MS = 15_000;

    /** 一个进行中的下载（按音轨 UUID 记，分块包只带音轨 UUID）。 */
    private static final class Pending {
        final UUID song;
        final String sha256;
        final int samples;
        long lastActivityMs;
        ChunkAssembler asm;
        int timelineLength;
        byte[] skinPng = new byte[0];
        String skinTextures = "";

        Pending(UUID song, TrackMeta meta, long now) {
            this.song = song;
            this.sha256 = meta.sha256();
            this.samples = meta.samples();
            this.lastActivityMs = now;
        }
    }

    /** 解码线程交回主线程的结果：decoded 为 null = 失败。 */
    private record Done(UUID song, UUID track, TrackCache.Decoded decoded) {}

    private final Consumer<CustomPacketPayload> send;
    private final Executor decoder;
    private final TrackCache cache;
    private final ClockSync sync;
    private final LongSupplier nanoClock;
    private final RemoteMix.Bus bus;

    private final Map<BlockPos, SongPlayback> playbacks = new HashMap<>();
    private final Map<UUID, Pending> pending = new HashMap<>();
    /** 音轨 → 最近一次请求的本机毫秒（成功后删掉；失败后留着卡住重试时间）。 */
    private final Map<UUID, Long> lastRequest = new HashMap<>();
    private final Set<UUID> decoding = new HashSet<>();
    private final ConcurrentLinkedQueue<Done> done = new ConcurrentLinkedQueue<>();
    private Object level;

    public SongPlaybacks(Consumer<CustomPacketPayload> send, Executor decoder, TrackCache cache, ClockSync sync,
                         LongSupplier nanoClock, RemoteMix.Bus bus) {
        this.send = send;
        this.decoder = decoder;
        this.cache = cache;
        this.sync = sync;
        this.nanoClock = nanoClock;
        this.bus = bus;
    }

    /**
     * 主线程每 tick。level 只比引用（换了就全部销毁）；player = 玩家位置（null = 不在世界里，全部销毁）；
     * states = 当前所有已知且没过期的录音台状态；facing = 录音台朝向（拿不到时返回 null，按北）。
     */
    public void tick(long nowMs, Object level, Vec3 player, Collection<SongState> states,
                     Function<BlockPos, Direction> facing) {
        if (level != this.level) {
            this.level = level;
            destroyAll();
        }
        if (player == null) { destroyAll(); return; }
        drainDecoded();
        expire(nowMs);
        Map<BlockPos, SongState> byPos = new HashMap<>();
        for (SongState s : states) byPos.put(s.pos().immutable(), s);
        // 拆：状态没了 / 换了一首歌 / 走远了
        Iterator<Map.Entry<BlockPos, SongPlayback>> it = playbacks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, SongPlayback> e = it.next();
            SongState s = byPos.get(e.getKey());
            if (s == null || !s.song().id().equals(e.getValue().songId()) || dist(e.getKey(), player) > DESTROY_RANGE) {
                e.getValue().destroy();
                it.remove();
            }
        }
        // 建 / 更新
        for (SongState s : byPos.values()) {
            BlockPos p = s.pos().immutable();
            SongPlayback pb = playbacks.get(p);
            if (pb == null) {
                if (dist(p, player) > CREATE_RANGE) continue;
                pb = new SongPlayback(p, s.song().id(), sync, nanoClock, bus);
                playbacks.put(p, pb);
            }
            pb.update(s.song(), facing.apply(p));
            fill(pb, nowMs, dist(p, player) <= CREATE_RANGE);
        }
    }

    private static double dist(BlockPos p, Vec3 player) { return Math.sqrt(p.getCenter().distanceToSqr(player)); }

    /** 缺的音轨：缓存里有就直接装；没有就在并发上限内请求（服务器只服务 64 格内的玩家，滞回区里不请求）。 */
    private void fill(SongPlayback pb, long nowMs, boolean mayRequest) {
        for (TrackMeta m : pb.missing()) {
            TrackCache.Decoded hit = cache.get(pb.songId(), m.sha256());
            if (hit != null) { pb.attach(m.id(), hit); continue; }
            if (!mayRequest || pending.containsKey(m.id()) || decoding.contains(m.id())) continue;
            if (pending.size() >= MAX_CONCURRENT) continue;
            Long last = lastRequest.get(m.id());
            if (last != null && nowMs - last <= RETRY_AFTER_MS) continue;
            lastRequest.put(m.id(), nowMs);
            pending.put(m.id(), new Pending(pb.songId(), m, nowMs));
            send.accept(new TrackRequest(pb.songId(), m.id()));
        }
    }

    /** 超时的下载放弃（lastRequest 留着：过了重试间隔再请求）。 */
    private void expire(long nowMs) {
        Iterator<Map.Entry<UUID, Pending>> it = pending.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Pending> e = it.next();
            if (nowMs - e.getValue().lastActivityMs >= TIMEOUT_MS) {
                RiffCraft.LOG.debug("Track {} download timed out", e.getKey());
                it.remove();
            }
        }
        // 很久以前的请求记录没用了（重试间隔早过了）
        lastRequest.values().removeIf(t -> nowMs - t > RETRY_AFTER_MS + TIMEOUT_MS);
    }

    /** 录音台被拆（SongRemoved）：立刻销毁它的回放。 */
    public void onRemoved(BlockPos pos) {
        SongPlayback pb = playbacks.remove(pos);
        if (pb != null) pb.destroy();
    }

    public void onDataBegin(TrackDataBegin m, long nowMs) {
        Pending p = pending.get(m.trackId());
        if (p == null || !p.song.equals(m.songId())) return;   // 没请求过（或已放弃）：不收
        if (p.asm != null || !p.sha256.equalsIgnoreCase(m.sha256())) {
            fail(m.trackId(), p.asm != null ? "duplicate begin" : "sha256 differs from the song state");
            return;
        }
        try {
            // 校验用 SongState 里元数据的哈希，不用对方自报的
            p.asm = new ChunkAssembler(m.totalBytes(), SongPayloads.CHUNK_BYTES, p.sha256, m.chunkCount(), m.totalBytes());
        } catch (IllegalArgumentException e) {
            fail(m.trackId(), e.getMessage());
            return;
        }
        p.timelineLength = m.timelineLength();
        p.skinPng = m.skinPng();
        p.skinTextures = m.skinTextures();
        p.lastActivityMs = nowMs;
    }

    public void onDataChunk(TrackDataChunk m, long nowMs) {
        Pending p = pending.get(m.trackId());
        if (p == null || p.asm == null) return;
        ChunkAssembler.Result r = p.asm.accept(m.index(), m.data());
        p.lastActivityMs = nowMs;
        if (r.rejected()) { fail(m.trackId(), r.reason()); return; }
        if (r.kind() != ChunkAssembler.Kind.DONE) return;
        pending.remove(m.trackId());
        byte[] all = p.asm.result();
        UUID track = m.trackId();
        decoding.add(track);
        Runnable job = () -> {
            TrackCache.Decoded d = null;
            try {
                d = decode(all, p.timelineLength, p.sha256, p.samples, p.skinPng, p.skinTextures);
            } catch (IOException | RuntimeException e) {
                RiffCraft.LOG.warn("Cannot decode track {}: {}", track, e.toString());
            }
            done.add(new Done(p.song, track, d));
        };
        try {
            decoder.execute(job);
        } catch (RuntimeException e) {   // 解码线程池已关（退出中）
            decoding.remove(track);
        }
    }

    private void fail(UUID track, String why) {
        RiffCraft.LOG.warn("Track {} download rejected: {}", track, why);
        pending.remove(track);
    }

    /** 解码好的放进缓存、装进所有在用这首歌的回放。 */
    private void drainDecoded() {
        Done d;
        while ((d = done.poll()) != null) {
            decoding.remove(d.track());
            if (d.decoded() == null) continue;   // 失败：lastRequest 留着，过了重试间隔再请求
            lastRequest.remove(d.track());
            cache.put(d.song(), d.decoded());
            for (SongPlayback pb : playbacks.values()) {
                if (pb.songId().equals(d.song())) pb.attach(d.track(), d.decoded());
            }
        }
    }

    /**
     * 整轨解码（后台线程）：bytes = opus 文件 ++ 时间线（后 timelineLength 字节）。
     * PCM 长度 = 元数据里的样本数（没有就按帧数 × 960），帧不够的部分是静音。
     */
    static TrackCache.Decoded decode(byte[] bytes, int timelineLength, String sha256, int samples,
                                     byte[] skinPng, String skinTextures) throws IOException {
        if (timelineLength < 0 || timelineLength > bytes.length) throw new IOException("bad timeline length");
        int opusLen = bytes.length - timelineLength;
        OpusTrackFile file = OpusTrackFile.decode(Arrays.copyOfRange(bytes, 0, opusLen));
        List<TimelineFrame> timeline = Timeline.decode(Arrays.copyOfRange(bytes, opusLen, bytes.length));
        long n = samples > 0 ? samples : (long) file.frames().size() * OpusCodec.FRAME;
        if (n > SongPayloads.MAX_SAMPLES) throw new IOException("track too long: " + n);
        float[] pcm = new float[(int) n];
        OpusCodec.Decoder dec = OpusCodec.decoder();
        float[] frame = new float[OpusCodec.FRAME];
        int at = 0;
        for (byte[] f : file.frames()) {
            if (at >= pcm.length) break;
            int got = dec.decode(f, f.length, frame);
            int k = Math.min(got, pcm.length - at);
            System.arraycopy(frame, 0, pcm, at, k);
            at += k;
        }
        return new TrackCache.Decoded(sha256, file.startSample(), pcm, timeline, skinPng, skinTextures);
    }

    private void destroyAll() {
        for (SongPlayback pb : playbacks.values()) pb.destroy();
        playbacks.clear();
    }

    /** 换世界 / 退出：销毁全部回放、忘掉进行中的下载（之后到达的分块不收）。 */
    public void clear() {
        destroyAll();
        pending.clear();
        lastRequest.clear();
        level = null;
    }

    /** 这台录音台的回放（没有为 null）。 */
    public SongPlayback get(BlockPos pos) { return playbacks.get(pos); }

    /** 所有回放（投影渲染用；不要修改）。 */
    public Collection<SongPlayback> all() { return playbacks.values(); }

    int inFlight() { return pending.size(); }
}
