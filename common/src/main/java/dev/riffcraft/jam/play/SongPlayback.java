package dev.riffcraft.jam.play;

import dev.riffcraft.api.SongSource;
import dev.riffcraft.block.SpeakerPairing;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.client.SpeakerRoute;
import dev.riffcraft.jam.clock.ClockSync;
import dev.riffcraft.jam.clock.TransportClock;
import dev.riffcraft.jam.song.Song;
import dev.riffcraft.jam.song.SourceRotation;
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

/**
 * 一个歌来源（录音台或唱机）的客户端回放（玩家在它 64 格内时存在，见 {@link SongPlaybacks}）。
 * 唱机的投影和声源按 {@link #update} 的朝向差绕唱机转（{@link SourceRotation}），录音台不转。
 * 只有"热"的（最近的几台，{@link #setHot}）拿着解码数据、出声、有投影；冷的只留元数据。
 * <ul>
 * <li>每条已解码的音轨一个 {@link RemoteMix.MixSource}（投影声源：按距离衰减、声像、× 主音量 × 唱片机），
 *     位置 = 录音台方块底面中心 + {@link TrackMeta#offset()}（录音者录音时站的地方）+ 当前帧的走动
 *     （{@link #updateSoundPositions}，和投影同一个坐标）；只在歌在放时挂在总线上。</li>
 * <li><b>定位</b>：每路一个跟随共享时钟的 {@link TransportClock}，按总线的块服务器时刻
 *     （{@link RemoteMix.Bus#chunkServerNanos}）定位——和节拍器用同一个值、不另加输出提前量，
 *     所以录音者听到的节拍器和已有音轨逐样本对齐，录音补偿的前提成立。</li>
 * <li><b>开始时刻</b>：照搬 SongService：startedAtServerMs &lt; 0 = 停；开始时刻在将来（录音预备拍）时到 0 才出声；
 *     REWIND 换了开始时刻，位置直接从新的 0 算起（旧位置淡出、新位置淡入）。</li>
 * <li><b>增益</b>：{@link #gainOf}（音量 × 静音 × 独奏，有人独奏时没独奏的为 0；导出 WAV 也用它），在 {@link #RAMP_SAMPLES} 个样本（5 ms）内线性过渡，避免咔哒。</li>
 * <li><b>淡入淡出</b>（都是 {@link #RAMP_SAMPLES}）：从 loop 中间开始出声（PLAY 晚到、走近才建回放）淡入；
 *     开始时刻落在这一块里（第一拍、预备拍结束）不淡入，起音要准；REWIND / 位置跳变时旧位置淡出、新位置淡入；
 *     STOP 时旧位置淡出，声源留在总线上到下一次 update 再拿掉。</li>
 * <li><b>姿势</b>：{@link #projections} 按"此刻 − 总线的出声提前量"取帧，和听到的声音对上。</li>
 * </ul>
 * <p>线程：{@link #update}、{@link #attach}、{@link #destroy}、{@link #projections} 在主线程；
 * 各音轨的 read 在输出线程（零分配、无锁、无 I/O，只读 volatile 快照）；read 顺手记下这一路的峰值给录音台的电平表
 * （{@link #meter}、{@link #masterMeter}，渲染线程读 volatile）。
 */
public final class SongPlayback {
    /** 增益变化的过渡长度：5 ms。 */
    public static final int RAMP_SAMPLES = 240;

    /**
     * 给投影渲染用：音轨元数据（已并入皮肤；朝向见 meta.yaw）、当前 loop 位置的时间线帧（逐帧的 yaw / pitch / bodyYaw）、
     * 投影脚下的世界坐标 = 来源方块底面中心 + meta.offset + frame.offset（录音时的走动）。唱机的 frame 已经转过朝向差
     * （offset、yaw、bodyYaw），worldPos 也是转过的；meta 原样（meta.yaw 不参与渲染）。
     */
    public record ProjectionState(TrackMeta meta, TimelineFrame frame, Vec3 worldPos) {}

    /**
     * 录音台主机的监听音箱快照（主线程）：配对（客户端那份只有音箱有效）、主机朝向、
     * unattenuated = 本机玩家接在这台主机上且处于可录音 / 录音中（伴奏不按距离衰减）。
     */
    public record DeskSpeakers(SpeakerPairing.Pair pair, Direction facing, boolean unattenuated) {}

    /** 在放的歌（不可变快照）：开始时刻（服务器毫秒）、一个 loop 的采样数。 */
    private record Play(long startedAtServerMs, long loopSamples) {}

    private final BlockPos pos;
    private final UUID songId;
    private final SongSource kind;
    private final ClockSync sync;
    /** 投影绕来源转的角度（0 / 90 / 180 / 270，主线程）：唱机朝向 − 录音台朝向，录音台为 0。 */
    private int yawDelta;
    private final RemoteMix.Bus bus;
    /** 按歌里的音轨顺序（主线程）。 */
    private final Map<UUID, Track> tracks = new LinkedHashMap<>();
    /** 同一份音轨按顺序的数组（主线程；电平表每帧读它，不建迭代器）。tracks 改了就重建。 */
    private Track[] ordered = new Track[0];
    private volatile Play play;
    /** 录音台主机的音箱快照（主线程；null = 还不知道 / 唱机）。配对完整时各音轨的声源改走音箱路由。 */
    private DeskSpeakers speakers;
    /** 刚 STOP：这一次 update 先不把声源从总线拿掉（输出线程要渲染淡出）。 */
    private boolean fadingOut;
    private boolean destroyed;
    /** 热 = 可以拿解码好的数据、挂总线（{@link SongPlaybacks} 只让最近的几台热）；冷的只留元数据。 */
    private boolean hot = true;

    /** 录音台的回放（J2 的写法）。 */
    public SongPlayback(BlockPos pos, UUID songId, ClockSync sync, RemoteMix.Bus bus) {
        this(pos, songId, SongSource.DESK, sync, bus);
    }

    /** sync 只用来判断时钟同步好了没有；位置按 bus 的共享时钟。kind = 这个位置上的来源种类。 */
    public SongPlayback(BlockPos pos, UUID songId, SongSource kind, ClockSync sync, RemoteMix.Bus bus) {
        this.pos = pos.immutable();
        this.songId = songId;
        this.kind = kind;
        this.sync = sync;
        this.bus = bus;
    }

    public BlockPos pos() { return pos; }

    public UUID songId() { return songId; }

    /** 来源种类（录音台 / 唱机）：同一位置换了种类，{@link SongPlaybacks} 重建回放。 */
    public SongSource sourceKind() { return kind; }

    /** 最近一次 {@link #update} 的朝向差（录音台为 0）。 */
    public int yawDelta() { return yawDelta; }

    /**
     * 主线程：收到这台的新状态。同步音轨列表、开始时刻、增益、位置和总线挂载。
     * yawDelta = {@link dev.riffcraft.jam.net.SongPayloads.SongState#yawDelta}：音轨基点（meta.offset）、逐帧偏移和朝向都绕竖轴转这么多
     * （{@link SourceRotation}），原点仍是方块底面中心，{@link #projections} 和声源位置都是转过之后的世界坐标。
     */
    public void update(Song song, int yawDelta) { update(song, yawDelta, Map.of()); }

    /**
     * 唱机的站位覆盖（{@link dev.riffcraft.jam.disc.PlayerOverrides}）：有覆盖的音轨，基点直接用覆盖的偏移（已经是唱机朝向下的值，
     * 替换掉"原偏移转 yawDelta"），朝向差（覆盖朝向 − 原朝向转过之后）再绕基点补转，投影的位置和声源一起动。
     */
    public void update(Song song, int yawDelta, Map<UUID, dev.riffcraft.jam.disc.PlayerOverrides.Offset> overrides) {
        if (destroyed) return;
        this.yawDelta = yawDelta;
        Play next = song.startedAtServerMs() < 0 ? null : new Play(song.startedAtServerMs(), song.loopSamples());
        // 音轨：按歌里的顺序重建映射，删掉没了的
        Map<UUID, Track> old = new LinkedHashMap<>(tracks);
        tracks.clear();
        boolean anySolo = anySolo(song.tracks());
        Vec3 base = deskBase();
        for (TrackMeta m : song.tracks()) {
            Track tr = old.remove(m.id());
            if (tr == null) tr = new Track(m.id());
            tr.setMeta(m);
            tr.target = gainOf(m, anySolo);
            var ov = overrides.get(m.id());
            Vec3 at = base.add(ov != null ? ov.offset() : SourceRotation.rotate(m.offset(), yawDelta));
            tr.overrideYaw = ov == null ? Float.NaN : ov.yaw();
            if (!at.equals(tr.base)) {   // 录音者站的地方；声源先放这里，之后由 updateSoundPositions 跟着帧走
                tr.base = at;
                tr.position = at;
            }
            tracks.put(m.id(), tr);
        }
        for (Track gone : old.values()) bus.remove(gone);
        ordered = tracks.values().toArray(new Track[0]);
        // 从停着到开始放：清掉停之前留下的峰值（停着时声源不在总线上，峰值没有回落），表从 0 起跳
        if (next != null && play == null) for (Track tr : tracks.values()) tr.peak = 0f;
        // 先给各路时钟定好歌，再发布 play，音频线程看到 play 时时钟已经是新的
        if (next != null) for (Track tr : tracks.values()) tr.clock.setSong(next.startedAtServerMs(), next.loopSamples());
        // STOP：这一次先把声源留在总线上渲染淡出，下一次 update 才拿掉——依赖 update 每 tick 都被调用（SongPlaybacks.tick 保证），
        // 否则停着的音轨会一直占着总线（虽然不出声）
        fadingOut = next == null && play != null;
        play = next;
        syncBus();
    }

    /** 有没有哪条在独奏（有就只放独奏的）。 */
    public static boolean anySolo(List<TrackMeta> tracks) {
        for (TrackMeta t : tracks) if (t.solo()) return true;
        return false;
    }

    /** 一条音轨的增益：静音为 0；有人独奏时没独奏的为 0；否则是音量（不小于 0）。回放和导出 WAV 共用这一条规则。 */
    public static float gainOf(TrackMeta m, boolean anySolo) {
        return m.muted() || (anySolo && !m.solo()) ? 0f : Math.max(0f, m.volume());
    }

    /**
     * 主线程：导出 WAV 用的快照——每条音轨的元数据和解码好的数据，按歌里的顺序；有任何一条还没有数据时为 null。
     * 解码数据不可变，可以交给后台线程。
     */
    public List<WavExport.Input> exportInputs() {
        List<WavExport.Input> out = new ArrayList<>();
        for (Track t : tracks.values()) {
            TrackCache.Decoded d = t.data;
            if (d == null) return null;
            out.add(new WavExport.Input(t.meta, d));
        }
        return out;
    }

    /** 录音台方块底面中心。 */
    private Vec3 deskBase() { return new Vec3(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5); }

    /**
     * 主线程：设成热 / 冷。变冷时把每路声源从总线拿掉并整个换成没有数据的新对象——旧对象里音频线程那份
     * （lastData / outData）也跟着丢掉，解码数据只剩 {@link TrackCache} 引用，由它的 LRU 管住内存。
     * 冷的录音台不下载、不出声、也没有投影（投影要时间线和皮肤，它们在音轨文件里）。
     */
    public void setHot(boolean hot) {
        if (this.hot == hot || destroyed) return;
        this.hot = hot;
        if (hot) return;   // 变热：数据由 SongPlaybacks 下一次 fill 从缓存装上
        for (Map.Entry<UUID, Track> e : tracks.entrySet()) {
            Track old = e.getValue();
            bus.remove(old);
            Track fresh = new Track(old.id);
            fresh.setMeta(old.meta);
            fresh.target = old.target;
            fresh.base = old.base;
            fresh.position = old.position;
            fresh.route = old.route;
            Play p = play;
            if (p != null) fresh.clock.setSong(p.startedAtServerMs(), p.loopSamples());
            e.setValue(fresh);
        }
        ordered = tracks.values().toArray(new Track[0]);
    }

    public boolean hot() { return hot; }

    /**
     * 主线程：更新主机的音箱快照，下一次 {@link #updateSoundPositions} 起生效。唱机不走音箱，直接忽略。
     * null 不会被调用（"区块没加载"由调用方保留上一次的值）。
     */
    public void setSpeakers(DeskSpeakers s) {
        if (kind != SongSource.DESK || destroyed) return;
        speakers = s;
    }

    /** 这条音轨此刻的路由：配对完整才有；lateral = 投影脚下相对主机中心在"右"轴上的分量（左负右正）。 */
    private SpeakerRoute routeFor(Vec3 at) {
        DeskSpeakers d = speakers;
        if (d == null || !d.pair().complete()) return null;
        return SpeakerRoute.of(d.pair().left().getCenter(), d.pair().right().getCenter(),
                SpeakerPairing.lateral(pos, d.facing(), at), d.unattenuated());
    }

    /** 主线程：有没有哪条音轨拿着解码好的数据。 */
    public boolean hasDecoded() {
        for (Track t : tracks.values()) if (t.data != null) return true;
        return false;
    }

    /** 主线程：这条音轨还没有数据（要从缓存拿或下载）。 */
    public List<TrackMeta> missing() {
        List<TrackMeta> out = new ArrayList<>();
        if (!hot) return out;
        for (Track t : tracks.values()) if (t.data == null) out.add(t.meta);
        return out;
    }

    /** 主线程：装上解码好的数据（sha 必须和这条音轨的元数据一致，否则忽略）。返回是否装上。 */
    public boolean attach(UUID trackId, TrackCache.Decoded d) {
        Track t = tracks.get(trackId);
        if (destroyed || !hot || t == null || !t.meta.sha256().equalsIgnoreCase(d.sha256())) return false;
        t.data = d;
        t.setMeta(t.meta);   // 数据变了：并入皮肤
        // 路由在挂上总线之前就定好：fill→attach 在本 tick 的 updateSoundPositions 之后，不先定的话新挂上的音轨要按投影出一个 tick
        if (kind == SongSource.DESK && t.position != null) t.route = routeFor(t.position);
        syncBus();
        return true;
    }

    /** 主线程：拿掉全部声源（解码数据留在 {@link TrackCache}）。之后本对象不再使用。 */
    public void destroy() {
        destroyed = true;
        play = null;
        for (Track t : tracks.values()) bus.remove(t);
        tracks.clear();
        ordered = new Track[0];
    }

    /** 歌在放、数据到了的音轨挂上总线；其余拿掉（停的时候不占着输出设备；刚 STOP 的那一次先留着渲染淡出）。 */
    private void syncBus() {
        boolean playing = play != null;
        for (Track t : tracks.values()) {
            if (playing && t.data != null) {
                // 重新挂上总线：换一份新的路由过渡状态，免得从上次挂着时留下的旧增益起渐变（音频线程每块只读一次引用，整份替换安全）
                if (!t.onBus) { t.fade = new RemoteMix.RouteFade(); t.onBus = true; }
                bus.add(t);
            } else if (!fadingOut || t.data == null) {
                bus.remove(t);
                t.onBus = false;
            }
        }
    }

    /**
     * 主线程：每条已有数据的音轨一个投影状态，按此刻正在听到的位置（此刻 − 总线的出声提前量）取。
     * 在放且开始时刻已过：当前 loop 位置的时间线帧；
     * 否则（停着 / 预备拍中）：首帧改成 playing = false（空闲姿势）。
     */
    public List<ProjectionState> projections(long serverNowMs) {
        List<ProjectionState> out = new ArrayList<>();
        Play p = play;
        long heard = heardMs(serverNowMs);
        for (Track t : tracks.values()) {
            TrackCache.Decoded d = t.data;
            if (d == null) continue;
            TimelineFrame f = rotated(frameAt(d, p, heard), t);
            out.add(new ProjectionState(t.metaWithSkin, f, t.base.add(f.offset())));
        }
        return out;
    }

    /**
     * 主线程每 tick：声源位置 = 此刻听到的那一帧的世界坐标（和 {@link #projections} 同一个算法），投影边弹边走时声音跟着走。
     * 写进 volatile，输出线程只读。
     */
    public void updateSoundPositions(long serverNowMs) {
        Play p = play;
        long heard = heardMs(serverNowMs);
        for (Track t : tracks.values()) {
            TrackCache.Decoded d = t.data;
            if (d == null) continue;
            Vec3 at = t.base.add(rotated(frameAt(d, p, heard), t).offset());
            if (!at.equals(t.position)) t.position = at;
            // 路由随投影位置（声像）走；没变就不重新发布，音频线程那边的过渡状态也不受打扰
            SpeakerRoute r = routeFor(at);
            if (!java.util.Objects.equals(r, t.route)) t.route = r;
        }
    }

    /** 帧绕来源转 yawDelta（偏移、头部 / 身体 yaw）；录音台（0）原样返回，不新建对象。 */
    private TimelineFrame rotated(TimelineFrame f) {
        return yawDelta == 0 ? f : SourceRotation.rotate(f, yawDelta);
    }

    /** 同上，再按这条音轨的覆盖补转（唱机面板调过朝向的音轨）。 */
    private TimelineFrame rotated(TimelineFrame f, Track t) {
        TimelineFrame r = rotated(f);
        int extra = yawExtra(t);
        return extra == 0 ? r : SourceRotation.rotate(r, extra);
    }

    /**
     * 这条音轨还要补转多少度：目标朝向（覆盖的朝向；没有覆盖时是 meta.yaw 转过 yawDelta）减去录出来的朝向
     * （{@link Timeline#baseYaw}）再减去已经转了的 yawDelta。录音台的转向键改的是 meta.yaw，没改过时恒为 0。
     */
    private int yawExtra(Track t) {
        TrackCache.Decoded d = t.data;
        if (d == null || d.timeline().isEmpty()) return 0;
        float target = Float.isNaN(t.overrideYaw) ? t.meta.yaw() + yawDelta : t.overrideYaw;
        return Math.round(net.minecraft.util.Mth.wrapDegrees(target - Timeline.baseYaw(d.timeline()) - yawDelta));
    }

    /** 此刻正在听到的服务器时刻 = 此刻 − 总线的出声提前量（声音混完到听到的时间）。 */
    private long heardMs(long serverNowMs) {
        long lead = bus.heardLeadNanos();
        return lead > 0 ? serverNowMs - Math.round(lead / 1e6) : serverNowMs;
    }

    /** 在放且开始时刻已过：当前 loop 位置的时间线帧；否则（停着 / 预备拍中）空闲姿势。 */
    private static TimelineFrame frameAt(TrackCache.Decoded d, Play p, long heardMs) {
        if (p == null || heardMs < p.startedAtServerMs()) return idle(d);
        long lp = Math.floorMod((heardMs - p.startedAtServerMs()) * (Song.SAMPLE_RATE / 1000), p.loopSamples());
        TimelineFrame f = Timeline.sample(d.timeline(), (int) (lp - d.startSample()));
        return f == null ? idle(d) : f;
    }

    private static TimelineFrame idle(TrackCache.Decoded d) {
        if (d.timeline().isEmpty()) return new TimelineFrame(0, false, (byte) 0, 0f, 0f, 0f, 0f, Vec3.ZERO);
        TimelineFrame f = d.timeline().get(0);
        return new TimelineFrame(f.samplePos(), false, (byte) 0, 0f, f.yaw(), f.pitch(), f.bodyYaw(), f.offset());
    }

    /**
     * 主线程（渲染）：第 trackIndex 条音轨（按歌里的顺序）此刻的电平表读数 0–1——本机听到的这一路（乘过音量 / 静音 / 独奏，
     * 不含距离衰减）的峰值，按 {@link #METER_DECAY} 回落。没有这一轨、不热、歌停着时为 0（停着时声源已离开总线，读数不再更新）。
     */
    public float meter(int trackIndex) {
        Track[] o = ordered;
        return trackIndex < 0 || trackIndex >= o.length || !hot || play == null ? 0f : o[trackIndex].peak;
    }

    /** 主线程（渲染）：总线电平 = 所有在发声的音轨峰值之和，夹到 1（录音台的 L、R 两条表都用它）。 */
    public float masterMeter() {
        if (!hot || play == null) return 0f;
        float sum = 0f;
        for (Track t : ordered) sum += t.peak;
        return Math.min(1f, sum);
    }

    /** 电平表回落：每 {@link #METER_DECAY_FRAMES} 个样本（10 ms）乘一次 0.85。 */
    public static final double METER_DECAY = 0.85;
    public static final int METER_DECAY_FRAMES = 480;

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
        /** 录音台底面中心 + meta.offset（主线程）。 */
        Vec3 base;
        /** 唱机站位覆盖的朝向（主线程；NaN = 没有覆盖）。 */
        float overrideYaw = Float.NaN;
        /** 声源位置：跟着当前帧走（主线程写、音频线程读）。 */
        volatile Vec3 position;
        volatile float target;
        /** 音箱路由（主线程整体替换、音频线程每块读一次）；null = 按投影位置混。 */
        volatile SpeakerRoute route;
        /** 路由过渡状态（只有音频线程碰）；只有录音台参与，唱机走原来的混音路径。 */
        private volatile RemoteMix.RouteFade fade = new RemoteMix.RouteFade();
        /** 当前是否挂在总线上（只有主线程碰；决定重新挂上时要不要换新的过渡状态）。 */
        private boolean onBus;
        /** 电平表：这一路最近输出块的峰值，带回落（音频线程写、渲染线程读）。 */
        volatile float peak;
        // 只在音频线程
        private float gain, rampTarget, rampStep;
        private boolean live;
        private int fadeIn = RAMP_SAMPLES;           // 淡入进度（= RAMP_SAMPLES 表示没在淡入）
        private Play lastPlay;                       // 上一块在放的歌、数据、loop 长度
        private TrackCache.Decoded lastData;
        private long lastLoop, nextRaw, nextLp;      // 下一块应该从哪儿接着放（不取模 / 取模）
        private TrackCache.Decoded outData;          // 正在淡出的旧位置
        private long outLp, outLoop;
        private float outGain;
        private int outLeft;

        Track(UUID id) {
            this.id = id;
            this.clock = new TransportClock(bus::chunkServerNanos);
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

        @Override public SpeakerRoute route() { return route; }

        @Override public RemoteMix.RouteFade fade() { return kind == SongSource.DESK ? fade : null; }

        /** 位置不接着上一块（REWIND、换了数据、时间线大跳）的门限：1 ms。追漂移时每块最多差 2～3 个样本，不算。 */
        private static final long JUMP_SAMPLES = Song.SAMPLE_RATE / 1000;

        @Override
        public boolean read(float[] block, int frames) {
            Play p = play;
            TrackCache.Decoded d = data;
            boolean ok = p != null && d != null && sync.synced() && bus.chunkServerNanos() != Long.MIN_VALUE;
            long raw = 0;
            if (ok) {
                raw = clock.nextAudioSample(frames);
                if (raw + frames <= 0) ok = false;   // 整块都在开始时刻之前（预备拍）
            }
            // 旧位置要淡出：停了 / 回到预备拍，或者位置不接着上一块
            if (live && (!ok || !p.equals(lastPlay) || d != lastData || Math.abs(raw - nextRaw) > JUMP_SAMPLES)) {
                outData = lastData;
                outLp = nextLp;
                outLoop = lastLoop;
                outGain = gain;
                outLeft = RAMP_SAMPLES;
                live = false;
            }
            float t = target;
            if (ok) {
                if (!live) {   // 开始出声：开始时刻落在这一块里就不淡入（第一拍的起音要准），从 loop 中间开始就淡入
                    live = true;
                    gain = rampTarget = t;
                    rampStep = 0f;
                    fadeIn = raw > 0 ? 0 : RAMP_SAMPLES;
                } else if (t != rampTarget) {
                    rampTarget = t;
                    rampStep = (t - gain) / RAMP_SAMPLES;
                }
                lastPlay = p;
                lastData = d;
                lastLoop = p.loopSamples();
                nextRaw = raw + frames;
                nextLp = Math.floorMod(nextRaw, lastLoop);
            }
            boolean sounding = ok && !(gain == 0f && rampTarget == 0f);
            if (!sounding && outLeft == 0) {
                meterBlock(0f, frames);   // 不出声的块：表照样回落
                return false;
            }
            float[] pcm = d == null ? null : d.pcm();
            long loop = p == null ? 1 : p.loopSamples();
            long start = d == null ? 0 : d.startSample();
            long lp = sounding && raw >= 0 ? Math.floorMod(raw, loop) : 0;
            float blockPeak = 0f;
            for (int i = 0; i < frames; i++) {
                float v = 0f;
                if (sounding) {
                    if (raw + i >= 0) {
                        long idx = lp - start;
                        if (idx >= 0 && idx < pcm.length) v = pcm[(int) idx];
                        if (++lp == loop) lp = 0;
                    }
                    if (gain != rampTarget) {
                        gain += rampStep;
                        if ((rampStep > 0f && gain > rampTarget) || (rampStep < 0f && gain < rampTarget) || rampStep == 0f) gain = rampTarget;
                    }
                    v *= gain;
                    if (fadeIn < RAMP_SAMPLES) v *= (float) ++fadeIn / RAMP_SAMPLES;
                }
                if (outLeft > 0) {
                    float env = (float) --outLeft / RAMP_SAMPLES;
                    long idx = outLp - outData.startSample();
                    float[] op = outData.pcm();
                    if (idx >= 0 && idx < op.length) v += op[(int) idx] * outGain * env;
                    if (++outLp == outLoop) outLp = 0;
                }
                block[i] = v;
                float a = Math.abs(v);
                if (a > blockPeak) blockPeak = a;
            }
            meterBlock(blockPeak, frames);
            return true;
        }

        /** 音频线程：peak = max(这一块的峰值, 旧 peak × 0.85^(frames / 480))。不分配、不加锁。 */
        private void meterBlock(float blockPeak, int frames) {
            float decayed = peak * (float) Math.pow(METER_DECAY, frames / (double) METER_DECAY_FRAMES);
            peak = Math.max(blockPeak, decayed);
        }
    }
}
