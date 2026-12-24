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
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TimelineFrame;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.util.ArrayList;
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

/**
 * 客户端：所有歌来源（录音台和唱机）回放的总管（只在客户端主线程用）。按方块坐标管理，所以"最近 {@value #MAX_HOT} 个热"
 * 把录音台和唱机算在一起；唱机的朝向差随 SongState 传给 {@link SongPlayback#update}。
 * <ul>
 * <li><b>冷热</b>：64 格内的录音台都留元数据，但只有最近的 {@value #MAX_HOT} 台"热"（下载、解码、出声、有投影），
 *     换热带 {@value #HOT_SWAP_MARGIN} 格滞回；冷台放掉解码数据，内存由 {@link TrackCache} 的 LRU 管住（spec §11：
 *     混"当前所在歌"的全部音轨）。冷台不显示投影：投影要的时间线和皮肤都在音轨文件里，显示就得下载。</li>
 * <li><b>生命周期</b>：状态已知且在 {@value #CREATE_RANGE} 格内的录音台建一个 {@link SongPlayback}；
 *     录音台被拆（{@link #onRemoved}）、状态过期被清掉（不在传入的状态里了）、换世界 / 退出（{@link #clear}）、
 *     走出 {@value #DESTROY_RANGE} 格（滞回，免得在边界上反复建拆）时销毁。解码数据留在 {@link TrackCache}。</li>
 * <li><b>下载</b>：只请求回放缺、缓存里也没有的音轨；同时最多 {@value #MAX_CONCURRENT} 个请求；
 *     失败（哈希不符、数据被拒、解码失败）或 {@value #TIMEOUT_MS} ms 没有进展时放弃，
 *     距上次请求超过 {@value #RETRY_AFTER_MS} ms（服务器的重复请求窗口是 10 秒）才重试。</li>
 * <li><b>校验</b>：Begin 自报的哈希、总字节都要和 SongState 里的 TrackMeta 一致；元数据的样本数不能超过这台的
 *     每轨上限（maxTrackSeconds × 48000）；收齐后按元数据的哈希校验。</li>
 * <li><b>重试</b>：超时放弃后重试时，旧传输的 Begin / 分块可能迟到。新的 Begin 重新开始拼；同一序号的分块只收第一次
 *     （同一哈希的数据按同样方式分块，重复的内容相同，直接丢掉），所以迟到的旧数据不会把重试搞死。</li>
 * <li><b>解码</b>：交给后台线程整轨解码成单声道 float PCM；结果经无锁队列交回主线程，放进缓存、装进回放。
 *     {@link #clear} 换一代（epoch），之后才解完的旧结果直接丢掉。</li>
 * </ul>
 */
public final class SongPlaybacks {
    public static final double CREATE_RANGE = 64;
    public static final double DESTROY_RANGE = 72;
    public static final int MAX_CONCURRENT = 2;
    /** 同时"热"（拿着解码好的 PCM、挂在总线上）的录音台最多几台。 */
    public static final int MAX_HOT = 2;
    /** 换热的滞回（格）：冷的那台要比最远的热台近这么多才换。 */
    public static final double HOT_SWAP_MARGIN = 4;
    /** 比服务器的重复请求窗口（10 秒）多留半秒，免得两边计时的误差让重试正好被当成重复。 */
    public static final long RETRY_AFTER_MS = 10_500;
    /** 请求后（或最后一块到达后）这么久没有新数据就算超时。 */
    public static final long TIMEOUT_MS = 15_000;

    /** 一个进行中的下载（按音轨 UUID 记，分块包只带音轨 UUID）。 */
    private static final class Pending {
        final UUID song;
        final String sha256;
        final int bytes;
        final int samples;
        final int maxSamples;
        long lastActivityMs;
        ChunkAssembler asm;
        /** 当前这次拼装已经收过的分块序号（重复的丢掉）。 */
        final java.util.BitSet got = new java.util.BitSet();
        int timelineLength;
        byte[] skinPng = new byte[0];
        String skinTextures = "";

        Pending(UUID song, TrackMeta meta, int maxSamples, long now) {
            this.song = song;
            this.sha256 = meta.sha256();
            this.bytes = meta.bytes();
            this.samples = meta.samples();
            this.maxSamples = maxSamples;
            this.lastActivityMs = now;
        }
    }

    /** 整轨解码函数（测试可换成会出错的）。 */
    @FunctionalInterface
    interface TrackDecoder {
        TrackCache.Decoded decode(byte[] bytes, int timelineLength, String sha256, int samples, int maxSamples,
                                  byte[] skinPng, String skinTextures) throws IOException;
    }

    private TrackDecoder trackDecoder = SongPlaybacks::decode;

    /** 测试用：换解码函数。 */
    void decodeWith(TrackDecoder d) { trackDecoder = d; }

    /** 解码线程交回主线程的结果：decoded 为 null = 失败；epoch 不是当前这一代的丢掉。 */
    private record Done(long epoch, UUID song, UUID track, TrackCache.Decoded decoded) {}

    private final Consumer<CustomPacketPayload> send;
    private final Executor decoder;
    private final TrackCache cache;
    private final ClockSync sync;
    private final RemoteMix.Bus bus;

    private final Map<BlockPos, SongPlayback> playbacks = new HashMap<>();
    /** 当前热的录音台（见 {@link #chooseHot}）。 */
    private final Set<BlockPos> hot = new HashSet<>();
    private final Map<UUID, Pending> pending = new HashMap<>();
    /** 音轨 → 最近一次请求的本机毫秒（成功后删掉；失败后留着卡住重试时间）。 */
    private final Map<UUID, Long> lastRequest = new HashMap<>();
    private final Set<UUID> decoding = new HashSet<>();
    private final ConcurrentLinkedQueue<Done> done = new ConcurrentLinkedQueue<>();
    /** 第几代：{@link #clear} 加一，旧一代的解码结果不要。 */
    private long epoch;
    private Object level;

    /** 某台唱机的站位覆盖（客户端缓存，{@link dev.riffcraft.jam.client.PlayerOffsetsClient}）；默认没有。 */
    private java.util.function.Function<BlockPos, Map<UUID, dev.riffcraft.jam.disc.PlayerOverrides.Offset>> offsets = p -> Map.of();

    public void offsets(java.util.function.Function<BlockPos, Map<UUID, dev.riffcraft.jam.disc.PlayerOverrides.Offset>> f) { offsets = f; }

    /**
     * 录音台主机的音箱快照查询（客户端读方块实体）：区块没加载 / 方块实体还没到时返回 null = 保留上一次的路由，
     * 不要因为区块暂时不可见就退回投影；加载了就返回当前配对（不完整的配对 = 退回投影）。唱机不问。
     */
    private java.util.function.Function<BlockPos, SongPlayback.DeskSpeakers> speakers = p -> null;

    public void speakers(java.util.function.Function<BlockPos, SongPlayback.DeskSpeakers> f) { speakers = f; }

    public SongPlaybacks(Consumer<CustomPacketPayload> send, Executor decoder, TrackCache cache, ClockSync sync,
                         RemoteMix.Bus bus) {
        this.send = send;
        this.decoder = decoder;
        this.cache = cache;
        this.sync = sync;
        this.bus = bus;
    }

    /**
     * 主线程每 tick。level 只比引用（换了就全部销毁）；player = 玩家位置（null = 不在世界里，全部销毁）；
     * states = 当前所有已知且没过期的录音台状态。
     */
    public void tick(long nowMs, Object level, Vec3 player, Collection<SongState> states) {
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
            // 同一位置换了来源种类（拆了录音台放上唱机）或唱机的朝向差变了：也重建，免得旧回放的投影站错地方
            if (s == null || !s.song().id().equals(e.getValue().songId()) || s.source() != e.getValue().sourceKind()
                    || s.yawDelta() != e.getValue().yawDelta() || dist(e.getKey(), player) > DESTROY_RANGE) {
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
                pb = new SongPlayback(p, s.song().id(), s.source(), sync, bus);
                playbacks.put(p, pb);
            }
            pb.update(s.song(), s.yawDelta(), offsets.apply(p));
        }
        chooseHot(player);
        // 声源跟着投影走：按此刻的服务器时刻更新各热台的声源位置（没对上时钟时按"还没开始"取）
        long serverNow = sync.synced() ? sync.serverNowMs(System.nanoTime()) : Long.MIN_VALUE / 4;
        for (SongPlayback pb : playbacks.values()) {
            if (!pb.hot()) continue;
            if (pb.sourceKind() == dev.riffcraft.api.SongSource.DESK) {
                SongPlayback.DeskSpeakers d = speakers.apply(pb.pos());
                if (d != null) pb.setSpeakers(d);
            }
            pb.updateSoundPositions(serverNow);
        }
        for (SongState s : byPos.values()) {
            BlockPos p = s.pos().immutable();
            SongPlayback pb = playbacks.get(p);
            if (pb == null || !pb.hot()) continue;
            fill(pb, nowMs, dist(p, player) <= CREATE_RANGE, s.maxTrackSeconds() * Song.SAMPLE_RATE);
        }
    }

    /**
     * 选热台（最多 {@value #MAX_HOT} 台）：原来热的留着（走进滞回区的也留着）；有空位就补上 {@value #CREATE_RANGE} 格内最近的冷台；
     * 冷台比最远的热台近 {@value #HOT_SWAP_MARGIN} 格以上才换，免得站在两台中间来回换（每次换都要重新从缓存装、可能重新下载）。
     * 选完把结果告诉每台回放（变冷的立刻放掉解码数据）。
     */
    private void chooseHot(Vec3 player) {
        hot.retainAll(playbacks.keySet());
        List<BlockPos> cold = new ArrayList<>();
        for (BlockPos p : playbacks.keySet()) if (!hot.contains(p) && dist(p, player) <= CREATE_RANGE) cold.add(p);
        cold.sort(java.util.Comparator.comparingDouble(p -> dist(p, player)));
        int next = 0;
        while (hot.size() < MAX_HOT && next < cold.size()) hot.add(cold.get(next++));
        while (next < cold.size()) {
            BlockPos far = null;
            for (BlockPos h : hot) if (far == null || dist(h, player) > dist(far, player)) far = h;
            BlockPos near = cold.get(next);
            if (far == null || dist(near, player) + HOT_SWAP_MARGIN >= dist(far, player)) break;
            hot.remove(far);
            hot.add(near);
            next++;
        }
        for (Map.Entry<BlockPos, SongPlayback> e : playbacks.entrySet()) e.getValue().setHot(hot.contains(e.getKey()));
    }

    private static double dist(BlockPos p, Vec3 player) { return Math.sqrt(p.getCenter().distanceToSqr(player)); }

    /** 缺的音轨：缓存里有就直接装；没有就在并发上限内请求（服务器只服务 64 格内的玩家，滞回区里不请求）。 */
    private void fill(SongPlayback pb, long nowMs, boolean mayRequest, int maxSamples) {
        for (TrackMeta m : pb.missing()) {
            TrackCache.Decoded hit = cache.get(pb.songId(), m.sha256());
            if (hit != null) { pb.attach(m.id(), hit); continue; }
            if (!mayRequest || pending.containsKey(m.id()) || decoding.contains(m.id())) continue;
            if (pending.size() >= MAX_CONCURRENT) continue;
            Long last = lastRequest.get(m.id());
            if (last != null && nowMs - last <= RETRY_AFTER_MS) continue;
            lastRequest.put(m.id(), nowMs);
            pending.put(m.id(), new Pending(pb.songId(), m, maxSamples, nowMs));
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
        if (!p.sha256.equalsIgnoreCase(m.sha256())) { fail(m.trackId(), "sha256 differs from the song state"); return; }
        if (m.totalBytes() != p.bytes) { fail(m.trackId(), "size " + m.totalBytes() + " != " + p.bytes); return; }
        if (p.samples > p.maxSamples) { fail(m.trackId(), "track longer than the limit: " + p.samples); return; }
        try {
            // 又来一个 Begin = 新的一次传输（重试）：重新开始拼。校验用 SongState 里元数据的哈希，不用对方自报的
            p.asm = new ChunkAssembler(m.totalBytes(), SongPayloads.CHUNK_BYTES, p.sha256, m.chunkCount(), m.totalBytes());
            p.got.clear();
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
        if (m.index() >= 0 && p.got.get(m.index())) return;   // 重复的（迟到的旧传输）：内容相同，丢掉
        ChunkAssembler.Result r = p.asm.accept(m.index(), m.data());
        p.lastActivityMs = nowMs;
        if (m.index() >= 0) p.got.set(m.index());
        if (r.rejected()) { fail(m.trackId(), r.reason()); return; }
        if (r.kind() != ChunkAssembler.Kind.DONE) return;
        pending.remove(m.trackId());
        byte[] all = p.asm.result();
        UUID track = m.trackId();
        decoding.add(track);
        long gen = epoch;
        Runnable job = () -> {
            TrackCache.Decoded d = null;
            try {
                d = trackDecoder.decode(all, p.timelineLength, p.sha256, p.samples, p.maxSamples, p.skinPng, p.skinTextures);
            } catch (Throwable e) {   // 含 OOM 等 Error：照样交回失败结果，否则这条永远卡在"解码中"、不会重试
                RiffCraft.LOG.warn("Cannot decode track {}: {}", track, e.toString());
                d = null;
            }
            done.add(new Done(gen, p.song, track, d));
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
            if (d.epoch() != epoch) continue;   // clear 之前开始的：不要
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
     * PCM 长度 = 元数据里的样本数（没有就按帧数 × 960 − 预跳过），帧不够的部分是静音；超过 maxSamples（这台的每轨上限）不解。
     * 解码输出的前 preSkip 个样本（编码器延迟）丢掉，pcm[0] 就是录音起点。WAV 导出读同一份 PCM，自动一致。
     */
    static TrackCache.Decoded decode(byte[] bytes, int timelineLength, String sha256, int samples, int maxSamples,
                                     byte[] skinPng, String skinTextures) throws IOException {
        if (timelineLength < 0 || timelineLength > bytes.length) throw new IOException("bad timeline length");
        int opusLen = bytes.length - timelineLength;
        OpusTrackFile file = OpusTrackFile.decode(Arrays.copyOfRange(bytes, 0, opusLen));
        List<TimelineFrame> timeline = Timeline.decode(Arrays.copyOfRange(bytes, opusLen, bytes.length));
        int skip = file.preSkip();
        long n = samples > 0 ? samples : Math.max(0, (long) file.frames().size() * OpusCodec.FRAME - skip);
        if (n > Math.min(maxSamples, SongPayloads.MAX_SAMPLES)) throw new IOException("track too long: " + n);
        float[] pcm = new float[(int) n];
        OpusCodec.Decoder dec = OpusCodec.decoder();
        float[] frame = new float[OpusCodec.FRAME];
        int at = 0;
        for (byte[] f : file.frames()) {
            if (at >= pcm.length) break;
            int got = dec.decode(f, f.length, frame);
            int from = Math.min(got, skip);   // 还在编码器延迟里的样本不要
            skip -= from;
            int k = Math.min(got - from, pcm.length - at);
            System.arraycopy(frame, from, pcm, at, k);
            at += k;
        }
        return new TrackCache.Decoded(sha256, 0, pcm, timeline, skinPng, skinTextures);
    }

    private void destroyAll() {
        for (SongPlayback pb : playbacks.values()) pb.destroy();
        playbacks.clear();
        hot.clear();
    }

    /** 换世界 / 退出：销毁全部回放、忘掉进行中的下载（之后到达的分块不收）和解码（之后解完的结果丢掉）。 */
    public void clear() {
        destroyAll();
        pending.clear();
        lastRequest.clear();
        epoch++;
        decoding.clear();
        done.clear();
        level = null;
    }

    /** 这台录音台的回放（没有为 null）。 */
    public SongPlayback get(BlockPos pos) { return playbacks.get(pos); }

    /** 所有回放（投影渲染用；不要修改）。 */
    public Collection<SongPlayback> all() { return playbacks.values(); }

    int inFlight() { return pending.size(); }
}
