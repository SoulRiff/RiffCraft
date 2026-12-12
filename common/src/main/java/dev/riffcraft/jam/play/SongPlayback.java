package dev.riffcraft.jam.play;

import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.clock.ClockSync;
import dev.riffcraft.jam.clock.TransportClock;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.Timeline;
import dev.riffcraft.jam.song.TimelineFrame;
import dev.riffcraft.jam.song.TrackMeta;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * 一台录音台的客户端回放（玩家在它 64 格内时存在，见 {@link SongPlaybacks}）。
 * <ul>
 * <li>每条已解码的音轨一个 {@link RemoteMix.MixSource}（投影声源：按距离衰减、声像、× 主音量 × 唱片机），
 *     位置 = 录音台 + {@link #projectionOffset}；只在歌在放时挂在总线上。</li>
 * <li><b>定位</b>：每路自己一个 {@link TransportClock}，在混音时按服务器时钟定位（和 {@code Metronome.read} 一样，
 *     不另加输出提前量），所以录音者听到的节拍器和已有音轨对齐，录音补偿的前提成立。</li>
 * <li><b>开始时刻</b>：照搬 SongService：startedAtServerMs &lt; 0 = 停；开始时刻在将来（录音预备拍）时到 0 才出声；
 *     REWIND 换了开始时刻，TransportClock 按值比较发现是新歌，直接跳到新的 0。</li>
 * <li><b>增益</b>：音量 × 静音 × 独奏（有人独奏时没独奏的为 0），在 {@link #RAMP_SAMPLES} 个样本（5 ms）内线性过渡，避免咔哒。</li>
 * </ul>
 * <p>线程：{@link #update}、{@link #attach}、{@link #destroy}、{@link #projections} 在主线程；
 * 各音轨的 read 在输出线程（零分配、无锁、无 I/O，只读 volatile 快照）。
 */
public final class SongPlayback {
    /** 投影离录音台中心的水平距离（格）。 */
    public static final double ARC_RADIUS = 2.5;
    /** 投影在录音台正前方左右各这么多度的弧上排开。 */
    public static final double ARC_HALF_DEG = 60;
    /** 增益变化的过渡长度：5 ms。 */
    public static final int RAMP_SAMPLES = 240;

    /** 给投影渲染用：音轨元数据（已并入皮肤）、当前 loop 位置的时间线帧、投影的世界坐标（脚下，不含 frame.offset）。 */
    public record ProjectionState(TrackMeta meta, TimelineFrame frame, Vec3 worldPos) {}

    /** 在放的歌（不可变快照）：开始时刻（服务器毫秒）、一个 loop 的采样数。 */
    private record Play(long startedAtServerMs, long loopSamples) {}

    private final BlockPos pos;
    private final UUID songId;
    private final ClockSync sync;
    private final LongSupplier nanoClock;
    private final RemoteMix.Bus bus;
    /** 按歌里的音轨顺序（主线程）。 */
    private final Map<UUID, Track> tracks = new LinkedHashMap<>();
    private Direction facing = Direction.NORTH;
    private volatile Play play;
    private boolean destroyed;

    public SongPlayback(BlockPos pos, UUID songId, ClockSync sync, LongSupplier nanoClock, RemoteMix.Bus bus) {
        this.pos = pos.immutable();
        this.songId = songId;
        this.sync = sync;
        this.nanoClock = nanoClock;
        this.bus = bus;
    }

    public BlockPos pos() { return pos; }

    public UUID songId() { return songId; }

    /**
     * 投影相对录音台方块底面中心的偏移（纯函数）：第 index 条（共 count 条）在录音台正前方（facing 方向）
     * {@link #ARC_RADIUS} 格的弧上，从 −{@link #ARC_HALF_DEG}° 到 +{@link #ARC_HALF_DEG}° 均匀排开；只有一条时在正前方。
     * 角度正方向 = 从 facing 往它的顺时针方向（俯视）转。
     */
    public static Vec3 projectionOffset(Direction facing, int index, int count) {
        double deg = count <= 1 ? 0 : -ARC_HALF_DEG + 2 * ARC_HALF_DEG * index / (count - 1);
        double a = Math.toRadians(deg);
        double fx = facing.getStepX(), fz = facing.getStepZ();
        Direction cw = facing.getClockWise();
        double rx = cw.getStepX(), rz = cw.getStepZ();
        double x = (fx * Math.cos(a) + rx * Math.sin(a)) * ARC_RADIUS;
        double z = (fz * Math.cos(a) + rz * Math.sin(a)) * ARC_RADIUS;
        return new Vec3(clean(x), 0, clean(z));
    }

    /** 把 1e-16 这样的浮点残渣归零（测试和坐标都更干净）。 */
    private static double clean(double v) { return Math.abs(v) < 1e-9 ? 0 : v; }

    /** 主线程：收到这台的新状态（或录音台朝向变了）。同步音轨列表、开始时刻、增益、位置和总线挂载。 */
    public void update(Song song, Direction facing) {
        if (destroyed) return;
        this.facing = facing == null ? Direction.NORTH : facing;
        Play next = song.startedAtServerMs() < 0 ? null : new Play(song.startedAtServerMs(), song.loopSamples());
        // 音轨：按歌里的顺序重建映射，删掉没了的
        Map<UUID, Track> old = new LinkedHashMap<>(tracks);
        tracks.clear();
        boolean anySolo = false;
        for (TrackMeta t : song.tracks()) anySolo |= t.solo();
        List<TrackMeta> list = song.tracks();
        for (int i = 0; i < list.size(); i++) {
            TrackMeta m = list.get(i);
            Track tr = old.remove(m.id());
            if (tr == null) tr = new Track(m.id());
            tr.setMeta(m);
            tr.target = m.muted() || (anySolo && !m.solo()) ? 0f : Math.max(0f, m.volume());
            tr.position = deskBase().add(projectionOffset(this.facing, i, list.size()));
            tracks.put(m.id(), tr);
        }
        for (Track gone : old.values()) bus.remove(gone);
        // 先给各路时钟定好歌，再发布 play，音频线程看到 play 时时钟已经是新的
        if (next != null) for (Track tr : tracks.values()) tr.clock.setSong(next.startedAtServerMs(), next.loopSamples());
        play = next;
        syncBus();
    }

    /** 录音台方块底面中心。 */
    private Vec3 deskBase() { return new Vec3(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5); }

    /** 主线程：这条音轨还没有数据（要从缓存拿或下载）。 */
    public List<TrackMeta> missing() {
        List<TrackMeta> out = new ArrayList<>();
        for (Track t : tracks.values()) if (t.data == null) out.add(t.meta);
        return out;
    }

    /** 主线程：装上解码好的数据（sha 必须和这条音轨的元数据一致，否则忽略）。返回是否装上。 */
    public boolean attach(UUID trackId, TrackCache.Decoded d) {
        Track t = tracks.get(trackId);
        if (destroyed || t == null || !t.meta.sha256().equalsIgnoreCase(d.sha256())) return false;
        t.data = d;
        t.setMeta(t.meta);   // 数据变了：并入皮肤
        syncBus();
        return true;
    }

    /** 主线程：拿掉全部声源（解码数据留在 {@link TrackCache}）。之后本对象不再使用。 */
    public void destroy() {
        destroyed = true;
        play = null;
        for (Track t : tracks.values()) bus.remove(t);
        tracks.clear();
    }

    /** 歌在放、数据到了的音轨挂上总线；其余拿掉（停的时候不占着输出设备）。 */
    private void syncBus() {
        boolean playing = play != null;
        for (Track t : tracks.values()) {
            if (playing && t.data != null) bus.add(t);
            else bus.remove(t);
        }
    }

    /**
     * 主线程：每条已有数据的音轨一个投影状态。在放且开始时刻已过：当前 loop 位置的时间线帧；
     * 否则（停着 / 预备拍中）：首帧改成 playing = false（空闲姿势）。
     */
    public List<ProjectionState> projections(long serverNowMs) {
        List<ProjectionState> out = new ArrayList<>();
        Play p = play;
        for (Track t : tracks.values()) {
            TrackCache.Decoded d = t.data;
            if (d == null) continue;
            TimelineFrame f;
            if (p != null && serverNowMs >= p.startedAtServerMs()) {
                long lp = Math.floorMod((serverNowMs - p.startedAtServerMs()) * (Song.SAMPLE_RATE / 1000), p.loopSamples());
                f = Timeline.sample(d.timeline(), (int) (lp - d.startSample()));
                if (f == null) f = idle(d);
            } else {
                f = idle(d);
            }
            out.add(new ProjectionState(t.metaWithSkin, f, t.position));
        }
        return out;
    }

    private static TimelineFrame idle(TrackCache.Decoded d) {
        if (d.timeline().isEmpty()) return new TimelineFrame(0, false, (byte) 0, 0f, 0f, 0f, 0f, Vec3.ZERO);
        TimelineFrame f = d.timeline().get(0);
        return new TimelineFrame(f.samplePos(), false, (byte) 0, 0f, f.yaw(), f.pitch(), f.bodyYaw(), f.offset());
    }

    /** 测试用：这条音轨在 loopPos 处的输出样本（数据 × 当前目标增益，不含过渡和距离）。没有数据为 0。 */
    public float trackSample(UUID track, long loopPos) {
        Track t = tracks.get(track);
        if (t == null || t.data == null) return 0f;
        return sampleAt(t.data, loopPos) * t.target;
    }

    private static float sampleAt(TrackCache.Decoded d, long loopPos) {
        long i = loopPos - d.startSample();
        return i >= 0 && i < d.pcm().length ? d.pcm()[(int) i] : 0f;
    }

    /** 测试 / 生命周期用：这条音轨的声源（没有为 null）。 */
    RemoteMix.MixSource source(UUID track) { return tracks.get(track); }

    /** 一条音轨的声源。 */
    private final class Track implements RemoteMix.MixSource {
        final UUID id;
        final TransportClock clock;
        // 主线程
        TrackMeta meta;
        TrackMeta metaWithSkin;
        private TrackCache.Decoded skinFrom;
        // 主线程写、音频线程读
        volatile TrackCache.Decoded data;
        volatile Vec3 position;
        volatile float target;
        // 只在音频线程
        private float gain, rampTarget, rampStep;
        private boolean live;

        Track(UUID id) {
            this.id = id;
            this.clock = new TransportClock(sync, nanoClock);
        }

        /** 每 tick 都会调：元数据和数据都没变时不重建（并皮肤要拷贝最多 16 KB）。 */
        void setMeta(TrackMeta m) {
            TrackCache.Decoded d = data;
            if (metaWithSkin != null && m.equals(meta) && d == skinFrom) return;
            meta = m;
            skinFrom = d;
            metaWithSkin = d == null ? m : new TrackMeta(m.id(), m.recorder(), m.recorderName(), m.sha256(), m.bytes(),
                    m.samples(), m.volume(), m.muted(), m.solo(), m.offset(), m.yaw(), m.guitarId(), m.color(),
                    m.strapColor(), m.strung(), d.skinPng(), d.skinTextures(), m.slimArms());
        }

        @Override public boolean projection() { return true; }

        @Override public Vec3 position() { return position; }

        @Override
        public boolean read(float[] block, int frames) {
            Play p = play;
            TrackCache.Decoded d = data;
            if (p == null || d == null || !sync.synced()) { live = false; return false; }
            long raw = clock.nextAudioSample(frames);
            if (raw + frames <= 0) { live = false; return false; }   // 整块都在开始时刻之前（预备拍）
            float t = target;
            if (!live) {   // 刚开始出声：直接用目标增益，不从 0 渐入（第一拍的起音要准）
                live = true;
                gain = rampTarget = t;
                rampStep = 0f;
            } else if (t != rampTarget) {
                rampTarget = t;
                rampStep = (t - gain) / RAMP_SAMPLES;
            }
            if (gain == 0f && rampTarget == 0f) return false;
            float[] pcm = d.pcm();
            long loop = p.loopSamples();
            long start = d.startSample();
            long lp = raw >= 0 ? Math.floorMod(raw, loop) : 0;
            for (int i = 0; i < frames; i++) {
                float v = 0f;
                if (raw + i >= 0) {
                    long idx = lp - start;
                    if (idx >= 0 && idx < pcm.length) v = pcm[(int) idx];
                    if (++lp == loop) lp = 0;
                }
                if (gain != rampTarget) {
                    gain += rampStep;
                    if ((rampStep > 0f && gain > rampTarget) || (rampStep < 0f && gain < rampTarget) || rampStep == 0f) gain = rampTarget;
                }
                block[i] = v * gain;
            }
            return true;
        }
    }
}
