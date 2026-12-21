package dev.riffcraft.jam.song;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.api.PlayingSong;
import dev.riffcraft.api.RecordedTrack;
import dev.riffcraft.api.SongSource;
import dev.riffcraft.api.event.RiffEvents;
import dev.riffcraft.api.event.SongPlaybackEvent;
import dev.riffcraft.api.event.TrackRecordedEvent;
import dev.riffcraft.block.DeskRec;
import dev.riffcraft.block.RecordPlayerBlock;
import dev.riffcraft.block.RecordPlayerBlockEntity;
import dev.riffcraft.block.RecordingDeskBlock;
import dev.riffcraft.jam.disc.DiscService;
import dev.riffcraft.jam.disc.DiscSnapshot;
import dev.riffcraft.jam.disc.DiscStore;
import dev.riffcraft.jam.disc.PlayerDiscHands;
import dev.riffcraft.jam.disc.PlayerOverrides;
import dev.riffcraft.jam.net.ChunkAssembler;
import dev.riffcraft.jam.net.LiveAudioRelay;
import dev.riffcraft.jam.net.SongPayloads;
import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.SongCommand;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.net.SongPayloads.TrackRequest;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadBegin;
import dev.riffcraft.jam.net.SongPayloads.TrackUploadChunk;
import dev.riffcraft.jam.net.SongServerSink;
import dev.riffcraft.net.RateLimiter;
import dev.riffcraft.net.StringWear;
import dev.riffcraft.platform.Platform;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * 服务器上的录音台服务：每台录音台一首歌，跑录音状态机（空闲 → 预备拍 → 录音 → 上传 → 空闲）、
 * 校验权限与上限、收上传、下发音轨、向 64 格内的玩家广播 {@link SongState}。
 * <p><b>可测</b>：核心方法（{@link #command}、{@link #uploadBegin}、{@link #uploadChunk}、{@link #trackRequest}、
 * {@link #tick}）只吃普通参数（{@link Actor}、{@link PlayerView}、时刻），发包走 {@link Broadcaster}；
 * 和 ServerPlayer 打交道的只有文件末尾的薄适配层。
 * <p><b>线程</b>：全部在服务器主线程调用（包处理、tick、方块实体回调都在主线程），SongStore 也只在这里碰。
 * <p><b>时钟</b>：服务器单调时钟毫秒（System.nanoTime()/1e6），歌的 startedAtServerMs 和各阶段起点都用它。
 * <p><b>重启</b>：单调时钟在进程重启后从别的值开始，存下来的 startedAtServerMs 失去意义。本服务选择
 * "载入时刻即开始时刻"：本次运行里第一次载入一首在放的歌（{@link #register}）时，把 startedAtServerMs
 * 重定为载入时刻并落盘，歌从 loop 开头继续放（不保留重启前的 loop 相位）；同一次运行里区块卸载再载入
 * 不会再重定（按歌 UUID 记在 {@code rebased} 里）。
 * 录到一半的那一条只在内存里，重启后自然丢弃（上传完成前不写任何文件）。
 * <p><b>公开 API</b>：音轨保存成功后发 {@link RiffEvents#TRACK_RECORDED}；已登记录音台的开始时刻一变就发
 * {@link RiffEvents#SONG_PLAYBACK}（只报走带变化：集中在 {@link #commit} 里，外加拆掉一台在放的录音台；
 * 区块载入 / 卸载、服务器关闭不发，定义见 {@link SongPlaybackEvent}）。{@link #playingSongs()} 的快照在每次
 * 歌或录音台集合变化时重建，"现在有哪些在放"以它为准。
 * <p><b>阶段起点（SongState.phaseStartedAtServerMs）</b>：COUNT_IN = 预备拍开始（可能在未来，录音起点 = 它 + 1 小节）；
 * RECORDING = 录音起点；UPLOADING = 录音结束；IDLE = -1。录音长度恒为一轮（歌的 loopSamples）。
 */
public final class SongService implements SongServerSink {
    /** 接入 / 开录 / 录音中：录音者必须在录音台中心这么多格内（含边界）。客户端用 RecordingDeskBlock.LINK_RANGE，同值、各自独立。 */
    public static final double RECORD_RANGE = 32;
    /** 广播状态 / 下发音轨 / 接受命令的范围（格）。 */
    public static final double NEAR_RANGE = 64;
    public static final long UPLOAD_TIMEOUT_MS = 30_000;
    /** 录音者的 TrackUploadBegin 可以比录音结束早这么多毫秒到（时钟误差）；到了就提前进入上传阶段。 */
    public static final long EARLY_UPLOAD_MS = 250;
    /**
     * 歌没按 loop 对齐时（停着，或在放但还没有音轨），预备拍从"按下录音 + 这么多毫秒"开始，而不是立刻开始：
     * 给录音者客户端收到状态（网络）、开录、打开远程输出设备的时间，预备拍第一下才不会已经过去。按 loop 对齐时不加。
     */
    public static final long COUNT_IN_LEAD_MS = 400;
    /**
     * 同一玩家两次刻录之间至少隔这么久（在任何 I/O 之前检查）。每次刻录都在服务器线程上同步复制整首歌（最多
     * maxBytesPerSong），快照又永不删除；创造模式不扣空白唱片，没有冷却就能无限快地写盘。只要调用了刻录出口就开始计时。
     */
    public static final long BURN_COOLDOWN_MS = 3000;
    /** 皮肤 PNG 上限：只收 64×64 或 64×32、≤ 16 KB。 */
    public static final int MAX_SKIN_BYTES = 16384;
    /** 投影偏移（录音开始时录音者相对录音台的位置）的合理上限：录音范围再放宽 2 格（= 34）。 */
    public static final double MAX_OFFSET = RECORD_RANGE + 2;
    /** 每隔多久检查一次"新走进 64 格的玩家"并补发状态。 */
    static final long SYNC_INTERVAL_MS = 500;
    /**
     * 心跳：每隔这么久把每台录音台的状态重发给附近所有人（状态没变也发）。
     * 客户端据此判断录音台还在（DeskStates.STALE_MS 内没收到就当作过期，关掉面板）；
     * 区块卸载、走出 64 格、服务器卡住时不会有 SongRemoved，只能靠它。
     */
    public static final long HEARTBEAT_MS = 2000;
    /** 被限速时各处理函数返回的原因（同一个对象，测试可以用 == 比）。 */
    public static final String RATE_LIMITED = "rate limited";
    /** 对唱机发命令时的拒绝原因。 */
    public static final String READ_ONLY = "read-only";

    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    // ───────────── 对外的小类型 ─────────────

    /** 录音阶段。比网络包的 RecPhase 多一层语义名，按名字一一对应。 */
    public enum RecordingPhase {
        IDLE, COUNT_IN, RECORDING, UPLOADING;

        SongPayloads.RecPhase wire() { return SongPayloads.RecPhase.valueOf(name()); }
    }

    /** 录音台的键：维度（如 "minecraft:overworld"）+ 方块坐标。 */
    public record DeskKey(String dim, BlockPos pos) {
        public DeskKey {
            Objects.requireNonNull(dim);
            pos = pos.immutable();
        }

        public static DeskKey of(Level level, BlockPos pos) { return new DeskKey(dimOf(level), pos); }

        Vec3 center() { return Vec3.atCenterOf(pos); }
    }

    /** 某个玩家此刻的样子（测试直接构造；服务器里由 ServerPlayer 转换）。playing = 手持吉他且在弹奏状态。 */
    public record PlayerView(String dim, Vec3 pos, boolean playing, boolean online) {}

    /** 发出操作的人。op = 有 OP 2 级权限（视同队长）。 */
    public record Actor(UUID id, String name, boolean op) {}

    /** 发包出口：nearby = 录音台 64 格内（且能收录音台包）的玩家；send = 发给某个玩家。 */
    public interface Broadcaster {
        Collection<UUID> nearby(DeskKey desk);

        void send(UUID player, CustomPacketPayload msg);
    }

    // ───────────── 内部状态 ─────────────

    /**
     * 一个歌的来源（名字沿用 J2 的"录音台"）：kind = DESK 是可编辑的录音台；PLAYER 是唱机里的只读唱片快照
     * （songId = 唱片 UUID，不进 bySong，开始时刻只在内存里，store 是快照库的只读视图）。
     */
    private static final class Desk {
        final DeskKey key;
        final SongSource kind;
        /** 唱机朝向 − 录音时录音台朝向（0 / 90 / 180 / 270）；录音台恒为 0。 */
        final int yawDelta;
        /** 读这首歌音轨的库：录音台 = 歌库；唱机 = 唱片快照库（只读）。 */
        final SongStore store;
        final UUID songId;
        Song song;
        RecordingPhase phase = RecordingPhase.IDLE;
        UUID recorder;
        String recorderName = "";
        long phaseStart = -1, recordStart, recordEnd;
        /** 开录时为对齐而改了歌的开始时刻：作废时若开始时刻还是 takeStartedAt，就恢复成 restoreStartedAt。 */
        boolean restore;
        long restoreStartedAt, takeStartedAt;
        /** 唱机的站位覆盖（只有 PLAYER 用；换 / 取唱片时随来源一起没了，存档在方块实体里）。 */
        final PlayerOverrides overrides = new PlayerOverrides();
        Set<UUID> seen = Set.of();   // 上次发过状态的附近玩家
        /** 上次写成的灯（null = 还没写成过：新建 / 区块重新载入后第一次一定报）。 */
        Boolean lampPlaying;
        DeskRec lampRec;

        Desk(DeskKey key, Song song, SongStore store) {
            this(key, song, SongSource.DESK, 0, store);
        }

        Desk(DeskKey key, Song song, SongSource kind, int yawDelta, SongStore store) {
            this.key = key;
            this.kind = kind;
            this.yawDelta = yawDelta;
            this.store = store;
            this.songId = song.id();
            this.song = song;
        }
    }

    private record Upload(Desk desk, TrackUploadBegin begin, ChunkAssembler assembler) {}

    /** 区块卸载时记下的唱机：哪张唱片、开始时刻（-1 = 停着）。同一次运行里区块再载入时沿用，loop 相位不变。 */
    private record Parked(UUID discId, long startedAt) {}

    private static final class Rates {
        final RateLimiter commands = new RateLimiter(10, 1000);
        final RateLimiter chunks = new RateLimiter(40, 1000);
        final RateLimiter requests = new RateLimiter(20, 1000);
        final RateLimiter links = new RateLimiter(4, 1000);
        /** 下一次允许刻录的服务器毫秒。 */
        long nextBurn = Long.MIN_VALUE;
    }

    private final SongStore store;
    private final Supplier<SongLimits> limits;
    private final Broadcaster out;
    private final Map<DeskKey, Desk> desks = new HashMap<>();
    private final Map<UUID, Desk> bySong = new HashMap<>();
    /** 区块卸载了的唱机（按位置，每台一条；放入、取出、拆掉时清掉）。只在内存里，重启后从头放。 */
    private final Map<DeskKey, Parked> parked = new HashMap<>();
    private final Map<UUID, Rates> rates = new HashMap<>();
    private final Map<UUID, Upload> uploads = new HashMap<>();   // 按玩家：每人同时只能有一个上传
    /** 最近一次入口给的服务器毫秒（接入心跳的时钟：测试里的 now 都是参数传进来的）。 */
    private long clock;
    /** 玩家和录音台的接入 / 预留位（只在内存里）。 */
    private final DeskLinks links = new DeskLinks(() -> clock);
    /** 上次发给每个玩家的 ArmState（没有 = 没预留位）；没变化就不重发。 */
    private final Map<UUID, SongPayloads.ArmState> armSent = new HashMap<>();
    /** 本次运行里已经重定过开始时刻的歌（见类注释"重启"）。 */
    private final Set<UUID> rebased = new HashSet<>();
    private final TrackServer tracks;
    /** 维度 id → 世界（只给 API 事件用；测试里返回 null）。 */
    private final Function<String, ServerLevel> levels;
    private long nextSync;
    /** 下一次清理孤立歌的服务器毫秒（第一次 tick 只定时：启动时 {@link #start} 已经清过一次）。 */
    private long nextPurge = Long.MIN_VALUE;
    /** 墙钟（孤立时刻按文件时间记，要用墙钟比）；测试可换。 */
    private Supplier<Instant> wallClock = Instant::now;
    private long nextHeartbeat = Long.MIN_VALUE;
    /** 在放的歌的快照（主线程写，任何线程读）。 */
    private volatile List<PlayingSong> playing = List.of();

    public SongService(SongStore store, Supplier<SongLimits> limits, Broadcaster out) {
        this(store, limits, out, dim -> null);
    }

    public SongService(SongStore store, Supplier<SongLimits> limits, Broadcaster out, Function<String, ServerLevel> levels) {
        this.store = store;
        this.limits = limits;
        this.out = out;
        this.levels = levels;
        this.tracks = new TrackServer(TrackServer.DEFAULT_CACHE_BYTES);
    }

    /**
     * 录音台的灯（主格方块状态 playing / rec，multipart 按它换常亮的灯、灯箱和音箱电源灯，§16）。服务只在值变了时调用；
     * 真正的实现（{@link #start} 里装上）只改已加载的主格、值不同才 setBlock。返回 true = 方块状态已经是这个值了
     * （写了或本来就是）；false 或抛异常 = 没写成，服务下一 tick 再试。测试换成记录调用的假实现。
     */
    public interface LampSink {
        boolean set(DeskKey key, boolean playing, DeskRec rec);
    }

    private LampSink lamps = (key, playing, rec) -> true;

    /** 换灯的出口（默认什么也不做）。 */
    public void lamps(LampSink sink) { lamps = sink; }

    /** 当前在放的歌（不可变列表；{@link dev.riffcraft.api.RiffCraftApi#currentSongs()} 读它）。任何线程可调。 */
    public List<PlayingSong> playingSongs() { return playing; }

    TrackServer trackServer() { return tracks; }

    /** 录音台歌的存储（刻录时从这里复制音轨）。 */
    public SongStore store() { return store; }

    /** 唱片快照库；服务器没接上（测试）时为 null。 */
    public DiscStore discs() { return discs; }

    /** 测试用（也给别的包的测试）：接上唱片快照库（服务器里由 {@link #start} 接）。 */
    public void discs(DiscStore d) { discs = d; }

    // ───────────── 唱机（J3） ─────────────

    /**
     * 唱机放入一张唱片（区块载入走 {@link #loadPlayer}）：读快照，登记成只读来源。同一位置已有来源时先移除。
     * playing = 在放：开始时刻 = now + {@link #COUNT_IN_LEAD_MS}（给客户端收状态、下载音轨的时间）。
     * 广播状态，并在放的话发 SONG_PLAYBACK。快照永不改动：开始时刻只在内存里。
     * @return OK；快照不在 = ABSENT；快照库没接上或读不出 = RETRY。
     */
    public Registration registerPlayer(DeskKey key, UUID discId, Direction playerFacing, boolean playing, long now) {
        parked.remove(key);
        return addPlayer(key, discId, playerFacing, playing ? now + COUNT_IN_LEAD_MS : -1, true, null);
    }

    /**
     * 区块载入（方块实体读完 NBT 之后）时唱机带着唱片：安静地重新登记，不算走带变化，不发 SONG_PLAYBACK（同录音台的 {@link #register}）。
     * <ul>
     *   <li>这个位置已经挂着同一张唱片：什么也不做（OK）。</li>
     *   <li>本次运行里这台唱机卸载前在放同一张唱片：沿用卸载前的开始时刻，loop 相位不变。</li>
     *   <li>否则（例如服务器重启后第一次载入）：在放的话开始时刻 = now + {@link #COUNT_IN_LEAD_MS}，同录音台的"载入时刻即开始时刻"。</li>
     * </ul>
     * playing = 方块实体存下来的"在放"（红石停掉的唱机重载后仍停着）。
     */
    public Registration loadPlayer(DeskKey key, UUID discId, Direction playerFacing, boolean playing, long now) {
        return loadPlayer(key, discId, playerFacing, playing, now, null);
    }

    /** 同上，带上方块实体存下来的站位覆盖（只留这张唱片里有的音轨）。 */
    public Registration loadPlayer(DeskKey key, UUID discId, Direction playerFacing, boolean playing, long now, PlayerOverrides saved) {
        Desk cur = desks.get(key);
        if (cur != null && cur.kind == SongSource.PLAYER && cur.songId.equals(discId)) return Registration.OK;
        Parked p = parked.remove(key);
        long start = !playing ? -1 : p != null && p.discId.equals(discId) && p.startedAt >= 0 ? p.startedAt : now + COUNT_IN_LEAD_MS;
        return addPlayer(key, discId, playerFacing, start, false, saved);
    }

    /** 登记一个唱机来源（开始时刻 start，-1 = 停着）。event = 算走带变化（放入唱片），发 SONG_PLAYBACK；区块载入不发。 */
    private Registration addPlayer(DeskKey key, UUID discId, Direction playerFacing, long start, boolean event, PlayerOverrides saved) {
        if (discs == null) return Registration.RETRY;
        Optional<DiscSnapshot> snap;
        try {
            snap = discs.load(discId);
        } catch (IOException e) {
            RiffCraft.LOG.warn("Cannot load disc {} for record player {} (will retry): {}", discId, key.pos(), e.toString());
            return Registration.RETRY;
        }
        if (snap.isEmpty()) return Registration.ABSENT;
        Desk old = desks.get(key);
        if (old != null) {
            if (old.kind == SongSource.PLAYER) removePlayer(old, false);
            else orphan(key);   // 录音台的位置被换成了唱机（非正常替换）：歌转孤立
        }
        DiscSnapshot ds = snap.get();
        Song song = ds.song().withStartedAt(start);
        Desk d = new Desk(key, song, SongSource.PLAYER, SourceRotation.yawDelta(ds.deskFacing(), playerFacing),
                discs.tracks());
        if (saved != null) {
            for (var e : saved.asMap().entrySet()) {
                if (find(song, e.getKey()) != null) d.overrides.put(e.getKey(), e.getValue().offset(), e.getValue().yaw());
            }
        }
        desks.put(key, d);
        broadcast(d);
        if (event) playbackChanged(d, -1);
        else publishPlaying();
        return Registration.OK;
    }

    /** 唱机取出唱片：告诉附近玩家这个来源没了，在放的话按停止处理，灯熄灭。快照不动。不是唱机时什么也不做。 */
    public void ejectPlayer(DeskKey key) {
        parked.remove(key);   // 没登记上（例如快照读不出）时也清掉卸载前记下的开始时刻
        Desk d = desks.get(key);
        if (d == null || d.kind != SongSource.PLAYER) return;
        removePlayer(d, true);
    }

    /** 拿掉一个唱机来源。sendRemoved = 告诉附近玩家（替换成新唱片时不发，新状态马上就到）。 */
    private void removePlayer(Desk d, boolean sendRemoved) {
        parked.remove(d.key);
        if (sendRemoved) {
            SongPayloads.SongRemoved gone = new SongPayloads.SongRemoved(d.key.pos());
            for (UUID p : out.nearby(d.key)) out.send(p, gone);
        }
        desks.remove(d.key);
        evictIfUnused(d.songId);
        playbackGone(d);
        // 唱机方块还在：灯熄灭（尽力而为，没写成也不重试——来源已经不在了）
        try {
            lamps.set(d.key, false, DeskRec.OFF);
        } catch (RuntimeException e) {
            RiffCraft.LOG.debug("Cannot update lamps of record player {}: {}", d.key, e.toString());
        }
    }

    /** 这个位置的来源种类；没有来源为空。 */
    public Optional<SongSource> sourceAt(DeskKey key) {
        Desk d = desks.get(key);
        return d == null ? Optional.empty() : Optional.of(d.kind);
    }

    /** 没有别的来源还在用这首歌（同一张唱片可能复制到两台唱机）时才逐出音轨缓存。 */
    private void evictIfUnused(UUID songId) {
        for (Desk o : desks.values()) if (o.songId.equals(songId)) return;
        tracks.evictSong(songId);
    }

    // ───────────── 刻录（J3） ─────────────

    /** 刻录唱片的出口（{@link DiscService#burn}）：null = 成功，否则是错误键。 */
    public interface BurnHook {
        String burn(Actor a, DeskKey key, Song song);
    }

    private BurnHook burnHook;
    /** 新手指南里程碑出口（UUID 对应的在线玩家，id）；服务器启动时装上，测试里默认什么都不做。 */
    private java.util.function.BiConsumer<UUID, String> milestone = (u, id) -> {};
    /** 测试用：换里程碑出口。 */
    void milestone(java.util.function.BiConsumer<UUID, String> sink) { milestone = sink; }
    private DiscStore discs;
    /** 唱片服务（刻录机导出等）；唱片库打不开时为 null。 */
    private DiscService discService;

    /** 唱片服务；唱片库打不开（刻录不可用）时为 null。 */
    public DiscService discService() { return discService; }

    /** 装上刻录出口（{@link #start} 里装；测试里直接装）。没装时 BURN 一律拒绝。 */
    public void burnHook(BurnHook hook) { burnHook = hook; }

    // ───────────── 方块实体用（Task 6） ─────────────

    /** 放置录音台：新建一首歌（队长 = 放置者）并登记。该位置若还挂着旧歌（方块被非正常替换），旧歌先转为孤立。 */
    public UUID create(DeskKey key, UUID leader) {
        if (desks.containsKey(key)) orphan(key);
        Song song = Song.create(UUID.randomUUID(), leader);
        store.save(song);
        Desk d = new Desk(key, song, store);
        desks.put(key, d);
        bySong.put(song.id(), d);
        broadcast(d);
        return song.id();
    }

    /**
     * 方块实体载入时登记它的歌。本次运行里第一次载入时按类注释重定开始时刻；已登记过（区块重载）则什么也不做。
     * @return 见 {@link Registration}：只有 ABSENT（文件确实不在）和 CLAIMED（已挂在别的录音台）才让方块实体放弃引用；
     *         读盘 / 解析出错是 RETRY。
     */
    public Registration register(DeskKey key, UUID songId, long nowMs) {
        Desk existing = desks.get(key);
        if (existing != null) return existing.songId.equals(songId) ? Registration.OK : Registration.CLAIMED;
        if (bySong.containsKey(songId)) return Registration.CLAIMED;
        Optional<Song> loaded;
        try {
            loaded = store.read(songId);
        } catch (IOException e) {   // 文件在但这次读不出：留着引用，下次再试
            RiffCraft.LOG.warn("Cannot load song {} for desk {} (will retry): {}", songId, key.pos(), e.toString());
            return Registration.RETRY;
        }
        if (loaded.isEmpty()) return Registration.ABSENT;
        Song song = loaded.get();
        if (rebased.add(songId) && song.startedAtServerMs() >= 0) {
            // 本次运行第一次载入：存下来的开始时刻属于上一个进程的单调时钟，重定到载入时刻并落盘，
            // 这样区块卸载再载入时读回的就是本次运行的值，不再重定（loop 相位和 currentSongs 的开始时刻都不变）
            song = song.withStartedAt(nowMs);
            try {
                store.save(song);
            } catch (RuntimeException e) {
                RiffCraft.LOG.warn("Cannot save re-based song {}: {}", songId, e.toString());
            }
        }
        Desk d = new Desk(key, song, store);
        desks.put(key, d);
        bySong.put(songId, d);
        publishPlaying();   // 区块载入不是走带变化：只更新快照，不发事件
        return Registration.OK;
    }

    /** {@link #register} 的结果。 */
    public enum Registration {
        /** 登记好了（或这台本来就挂着这首歌）。 */
        OK,
        /** 歌文件确实不在了：方块实体可以放弃这个引用。 */
        ABSENT,
        /** 这首歌已挂在另一台录音台上（例如 /clone 复制了方块实体）：放弃引用。 */
        CLAIMED,
        /** 读盘或解析出错（文件还在）：保留引用，下次使用 / 下次登记时重试，绝不在这个 id 上另建新歌。 */
        RETRY;

        /** 方块实体该不该丢掉手里的歌 UUID。 */
        public boolean dropsSong() { return this == ABSENT || this == CLAIMED; }

        public boolean ok() { return this == OK; }
    }

    /** 拆掉录音台：放弃进行中的录音，告诉附近玩家录音台没了，歌移到 orphaned/。 */
    public void orphan(DeskKey key) {
        Desk d = desks.get(key);
        if (d == null) return;
        if (d.kind == SongSource.PLAYER) {   // 唱机没有可孤立的歌：按取出处理，快照不动
            removePlayer(d, true);
            return;
        }
        abandon(d);
        List<UUID> reserved = links.reservedPlayers(key);
        links.deskRemoved(key);
        for (UUID p : reserved) sendArm(p);
        SongPayloads.SongRemoved gone = new SongPayloads.SongRemoved(key.pos());
        for (UUID p : out.nearby(key)) out.send(p, gone);
        desks.remove(key);
        bySong.remove(d.songId);
        tracks.evictSong(d.songId);
        playbackGone(d);
        try {
            store.orphan(d.songId);
        } catch (RuntimeException e) {
            RiffCraft.LOG.warn("Cannot orphan song {}: {}", d.songId, e.toString());
        }
    }

    /**
     * 录音台 / 唱机所在区块卸载：只从内存里拿掉，歌留在原处（区块再载入时方块实体会重新登记）。
     * 进行中的录音作废（录音者已经不在附近了）；songId 不符（该位置已换成别的歌）时什么也不做。
     */
    public void unregister(DeskKey key, UUID songId) {
        Desk d = desks.get(key);
        if (d == null || !d.songId.equals(songId)) return;
        abandon(d);
        desks.remove(key);
        if (d.kind == SongSource.PLAYER) parked.put(key, new Parked(d.songId, d.song.startedAtServerMs()));
        if (bySong.get(d.songId) == d) bySong.remove(d.songId);
        evictIfUnused(d.songId);
        publishPlaying();   // 区块卸载不是走带变化：只更新快照，不发事件
    }

    /**
     * 红石控制（不受权限限制，录音台和唱机都适用）：powered = 上升沿 → 播放；false = 下降沿 → 停止。
     * 与按键 PLAY / STOP 走同一套 {@link #play} / {@link #stop}。
     * @return true = 执行了（已广播；已经在放 / 已经停着也算）。
     */
    public boolean redstone(DeskKey key, boolean powered, long now) {
        Desk d = desks.get(key);
        if (d == null) return false;
        String r = powered ? play(d, now) : stop(d);
        if (r == null) broadcast(d);
        return r == null;
    }

    /** 右键打开面板时：立刻把当前状态单独发给这个玩家（不等补发 / 心跳）。该位置没有录音台时什么也不做。 */
    public void sendState(DeskKey key, UUID player) {
        Desk d = desks.get(key);
        if (d == null) return;
        out.send(player, state(d));
        if (d.kind == SongSource.PLAYER) out.send(player, offsetsOf(d));
    }

    /** 唱机的站位覆盖包（空表也发：客户端据此清掉旧的）。 */
    private SongPayloads.PlayerOffsets offsetsOf(Desk d) {
        return new SongPayloads.PlayerOffsets(d.key.pos(), d.overrides.asMap());
    }

    public Optional<Song> songAt(DeskKey key) {
        Desk d = desks.get(key);
        return d == null ? Optional.empty() : Optional.of(d.song);
    }

    public RecordingPhase phase(DeskKey key) {
        Desk d = desks.get(key);
        return d == null ? RecordingPhase.IDLE : d.phase;
    }

    /** 当前录音者，没人在录为 null。 */
    public UUID recorder(DeskKey key) {
        Desk d = desks.get(key);
        return d == null ? null : d.recorder;
    }

    /** 本条的录音起点（服务器毫秒）；空闲时无意义。 */
    public long recordStartMs(DeskKey key) {
        Desk d = desks.get(key);
        return d == null ? -1 : d.recordStart;
    }

    public long phaseStartedAtMs(DeskKey key) {
        Desk d = desks.get(key);
        return d == null || d.phase == RecordingPhase.IDLE ? -1 : d.phaseStart;
    }

    // ───────────── 命令 ─────────────

    /** @return null = 执行了；否则是拒绝原因。 */
    public String command(Actor a, PlayerView v, SongCommand c, long now) {
        clock = now;
        if (!rates(a.id()).commands.allow(now)) return RATE_LIMITED;
        if (v == null || !v.online()) return "offline";
        Desk d = desks.get(new DeskKey(v.dim(), c.pos()));
        if (d == null) return "no desk";
        if (d.kind == SongSource.PLAYER) return READ_ONLY;   // 唱机里是只读快照：任何命令都不接
        if (!within(d, v, NEAR_RANGE)) return "too far";
        Song s = d.song;
        if (!SongPermissions.allowed(s, a.id(), a.op(), c.op(), c.target())) return "denied";
        // 刻录不改歌、不广播（F12）：在下面的 broadcast 之前单独处理
        if (c.op() == Op.BURN) return burn(d, a, now);
        String r = switch (c.op()) {
            case RECORD -> record(d, a, v, now);
            case STOP_RECORD -> {
                if (d.phase == RecordingPhase.IDLE) yield "not recording";
                if (!a.id().equals(d.recorder) && SongPermissions.role(s, a.id(), a.op()) != SongPermissions.Role.LEADER) {
                    yield "not your take";
                }
                abandon(d);
                yield null;
            }
            case PLAY -> play(d, now);
            case STOP -> stop(d);
            // 作废进行中的录音可能恢复歌的开始时刻，所以之后读 d.song，不用上面的 s
            case REWIND -> {
                abandonIfTiming(d);
                yield d.song.startedAtServerMs() < 0 ? null : commit(d, d.song.withStartedAt(now));   // 停着就已经在开头
            }
            case MUTE -> editTrack(d, c.target(), t -> t.withMuted(c.flag()));
            case SOLO -> editTrack(d, c.target(), t -> t.withSolo(c.flag()));
            case VOLUME -> editTrack(d, c.target(), t -> t.withVolume(Math.max(0f, Math.min(1f, c.value()))));
            case DELETE_TRACK -> deleteTrack(d, c.target());
            case CLEAR -> clear(d);
            case SET_SETTINGS -> settings(d, c.a(), c.b(), c.flag());
            case RENAME -> commit(d, s.withName(sanitize(c.text(), SongPayloads.MAX_NAME)));
            case SET_CREDITS -> commit(d, s.withCredits(Credits.decode(c.text())));   // decode 里截断、过滤格式码
            case ADD_MEMBER -> {
                if (c.target() == null) yield "no target";
                if (s.members().contains(c.target())) yield null;
                if (s.members().size() >= SongPayloads.MAX_MEMBERS) yield "band full";
                Set<UUID> m = new HashSet<>(s.members());
                m.add(c.target());
                String res = commit(d, s.withMembers(m));
                if (res == null) milestone.accept(c.target(), dev.riffcraft.guide.Milestones.BAND_MEMBER);
                yield res;
            }
            case REMOVE_MEMBER -> {
                if (c.target() == null) yield "no target";
                if (c.target().equals(s.leader())) yield "cannot remove leader";
                Set<UUID> m = new HashSet<>(s.members());
                m.remove(c.target());
                String res = commit(d, s.withMembers(m));
                if (res == null) dropReservation(d, c.target());
                yield res;
            }
            case BURN -> throw new IllegalStateException("BURN is handled above");
        };
        if (r == null) broadcast(d);
        return r;
    }

    /** 被移出乐队的人：进行中的录音作废，预留位释放（不然他占着名额谁也清不掉），并把灯的状态发给他。 */
    private void dropReservation(Desk d, UUID player) {
        if (player.equals(d.recorder)
                && (d.phase == RecordingPhase.COUNT_IN || d.phase == RecordingPhase.RECORDING)) {
            fail(d, "recorder removed from the band");
        }
        if (links.reservation(player).filter(d.key::equals).isPresent()) {
            links.cancel(player);
            sendArm(player);
        }
    }

    /**
     * 录音台面板调整某条投影的站位（挪半格 / 转 15°）。权限同音量（本人的音轨，队长全部）；越过 MAX_OFFSET 拒绝。
     * deskFacing 是录音台主格的朝向（调用方从方块读）。@return null = 执行了；否则是拒绝原因。
     */
    public String moveTrack(Actor a, PlayerView v, SongPayloads.MoveProjection m, Direction deskFacing, long now) {
        clock = now;
        if (!rates(a.id()).commands.allow(now)) return RATE_LIMITED;
        return moveDeskTrack(a, v, m, deskFacing);
    }

    /** 方块的种类：录音台 / 唱机（resolve 返回给 {@link #moveAt}）。facing = 主格朝向。 */
    public record Target(DeskKey key, Direction facing, boolean player) {}

    /**
     * 真服务器的入口（站位键和取出键共用的前置检查）：先限速（commands），再看客户端给的位置离玩家够不够近（RECORD_RANGE + 1）、
     * 区块是否已载入——都过了才读方块状态（可能触发区块加载）。和 {@link #deskLinkAt} 同一个顺序。
     * @return null = 通过；否则拒绝原因。
     */
    private String guardAt(Actor a, PlayerView v, BlockPos pos, java.util.function.BooleanSupplier loaded, long now) {
        clock = now;
        if (!rates(a.id()).commands.allow(now)) return RATE_LIMITED;
        if (v == null || !v.online()) return "offline";
        double r = RECORD_RANGE + 1;
        if (v.pos().distanceToSqr(Vec3.atCenterOf(pos)) > r * r) return "too far";
        if (!loaded.getAsBoolean()) return "not loaded";
        return null;
    }

    /**
     * 站位键：按 pos 处的方块分流。录音台改歌里的音轨（{@link #moveDeskTrack}）；唱机改这台的覆盖表（谁都能调，没有权限检查）。
     * resolve 返回 null = 这里不是录音台 / 唱机。
     */
    public String moveAt(Actor a, PlayerView v, SongPayloads.MoveProjection m, java.util.function.BooleanSupplier loaded,
                         Function<BlockPos, Target> resolve, long now) {
        String g = guardAt(a, v, m.pos(), loaded, now);
        if (g != null) return g;
        Target t = resolve.apply(m.pos());
        if (t == null) return "not a desk";
        return t.player() ? movePlayerTrack(t, m) : moveDeskTrack(a, v, m, t.facing());
    }

    /**
     * 唱机的站位：offset / yaw 存在这台的覆盖表里（见 {@link PlayerOverrides}，唱机朝向下的最终值）。
     * reset = 删掉这条覆盖；越过 MAX_OFFSET 拒绝。有变化就存档并发给附近玩家。
     */
    private String movePlayerTrack(Target t, SongPayloads.MoveProjection m) {
        Desk d = desks.get(t.key());
        if (d == null || d.kind != SongSource.PLAYER) return "no disc";
        TrackMeta tm = m.track() == null ? null : find(d.song, m.track());
        if (tm == null) return "no such track";
        if (m.reset()) {
            d.overrides.remove(tm.id());
        } else {
            Optional<PlayerOverrides.Offset> next = d.overrides.step(tm, d.yawDelta, m.dx(), m.dz(), m.dyaw(), t.facing());
            if (next.isEmpty()) return "offset too far";
            d.overrides.put(tm.id(), next.get().offset(), next.get().yaw());
        }
        overridesSink.accept(d.key, d.overrides.copy());
        SongPayloads.PlayerOffsets po = offsetsOf(d);
        for (UUID p : out.nearby(d.key)) out.send(p, po);
        return null;
    }

    /** 取出唱片的交互距离（格）：和原版方块交互距离一致（6），再留 1 格余量。 */
    public static final double EJECT_REACH = 6 + 1;

    /**
     * 唱机取出键：把唱片直接给到发包的人，所以按"方块交互"的规矩来——先过 {@link #guardAt}（限速 / 在线 / 33 格 / 已载入），
     * 再要求在交互距离内、不是旁观者、且 mayInteract 允许（出生点保护、领地类模组都在这里挡；由调用方读世界）。
     * 都过了、确实是唱机，才交给 eject（取出唱片、发给玩家）。
     */
    public String ejectAt(Actor a, PlayerView v, BlockPos pos, boolean spectator, java.util.function.BooleanSupplier loaded,
                          java.util.function.BooleanSupplier mayInteract, Function<BlockPos, Target> resolve,
                          java.util.function.Consumer<Target> eject, long now) {
        String g = guardAt(a, v, pos, loaded, now);
        if (g != null) return g;
        if (spectator) return "spectator";
        if (v.pos().distanceToSqr(Vec3.atCenterOf(pos)) > EJECT_REACH * EJECT_REACH) return "out of reach";
        if (!mayInteract.getAsBoolean()) return "not allowed";
        Target t = resolve.apply(pos);
        if (t == null || !t.player()) return "not a record player";
        eject.accept(t);
        return null;
    }

    /** 唱机站位覆盖的存档出口（方块实体）；默认什么都不做。 */
    public interface OverridesSink { void accept(DeskKey key, PlayerOverrides overrides); }

    private OverridesSink overridesSink = (key, o) -> {};

    public void overridesSink(OverridesSink sink) { overridesSink = sink; }

    private String moveDeskTrack(Actor a, PlayerView v, SongPayloads.MoveProjection m, Direction deskFacing) {
        if (v == null || !v.online()) return "offline";
        Desk d = desks.get(new DeskKey(v.dim(), m.pos()));
        if (d == null) return "no desk";
        if (d.kind == SongSource.PLAYER) return READ_ONLY;
        if (!within(d, v, NEAR_RANGE)) return "too far";
        if (m.reset()) return "no reset on desk";
        if (!SongPermissions.allowed(d.song, a.id(), a.op(), Op.VOLUME, m.track())) return "denied";
        TrackMeta t = m.track() == null ? null : find(d.song, m.track());
        if (t == null) return "no such track";
        Optional<TrackMeta> moved = ProjectionMove.apply(t, m.dx(), m.dz(), m.dyaw(), deskFacing);
        if (moved.isEmpty()) return "offset too far";
        String r = editTrack(d, m.track(), x -> moved.get());
        if (r == null) broadcast(d);
        return r;
    }

    /** 刻录：没有音轨、有人在录（预备拍和上传中也算）、出口没装、本人冷却中都拒绝，然后交给刻录出口。 */
    private String burn(Desk d, Actor a, long now) {
        if (d.song.tracks().isEmpty()) return DiscService.NOTHING_TO_BURN;
        if (d.phase != RecordingPhase.IDLE) return DiscService.BUSY;
        if (burnHook == null) return DiscService.UNAVAILABLE;
        Rates r = rates(a.id());
        if (now < r.nextBurn) return DiscService.COOLDOWN;
        r.nextBurn = now + BURN_COOLDOWN_MS;
        return burnHook.burn(a, d.key, d.song);
    }

    /** 播放：已经在放就不动（不回到开头）。不广播。 */
    private String play(Desk d, long now) {
        return d.song.startedAtServerMs() >= 0 ? null : commit(d, d.song.withStartedAt(now));
    }

    /** 停止：预备拍 / 录音中的那一条作废（可能恢复歌的开始时刻，所以之后读 d.song）。不广播。 */
    private String stop(Desk d) {
        abandonIfTiming(d);
        return d.song.startedAtServerMs() < 0 ? null : commit(d, d.song.withStartedAt(-1));
    }

    private String record(Desk d, Actor a, PlayerView v, long now) {
        if (d.phase != RecordingPhase.IDLE) return "busy";
        for (Desk o : desks.values()) if (a.id().equals(o.recorder)) return "already recording elsewhere";
        if (!within(d, v, RECORD_RANGE)) return "too far to record";
        if (!v.playing()) return "not playing";
        Song s = d.song;
        SongLimits lim = limits.get();
        String limit = lim.recordProblem(s);
        if (limit != null) return limit;
        if (!links.linked(a.id()).filter(d.key::equals).isPresent()) return "not linked";
        if (!links.reservation(a.id()).filter(d.key::equals).isPresent()) return "no reservation";

        long bar = s.barMs();
        double loopMs = s.loopMs();
        long start;
        if (s.startedAtServerMs() >= 0 && !s.tracks().isEmpty()) {
            // 在放：下一轮开头，且留得出提前量 + 完整 1 小节预备拍（客户端要先收到状态、开好输出，第一下咔嗒才不丢）
            long s0 = s.startedAtServerMs();
            long earliest = now + COUNT_IN_LEAD_MS + bar;
            long k = (long) Math.ceil((earliest - s0) / loopMs);
            start = s0 + Math.round(k * loopMs);
            if (start < earliest) start = s0 + Math.round((k + 1) * loopMs);   // 浮点舍入兜底
        } else {
            // 没有音轨（或歌停着）：提前量 + 1 小节预备拍后开录，并让 loop 0 对齐录音起点（已有音轨随之一起放）
            start = now + COUNT_IN_LEAD_MS + bar;
            String err = commit(d, s.withStartedAt(start));
            if (err != null) return err;
            d.restore = true;
            d.restoreStartedAt = s.startedAtServerMs();
            d.takeStartedAt = start;
        }
        d.phase = RecordingPhase.COUNT_IN;
        d.recorder = a.id();
        d.recorderName = sanitize(a.name(), SongPayloads.MAX_PLAYER_NAME);
        d.recordStart = start;
        d.recordEnd = start + Math.round(loopMs);
        d.phaseStart = start - bar;
        return null;
    }

    private String editTrack(Desk d, UUID track, UnaryOperator<TrackMeta> edit) {
        if (track == null || find(d.song, track) == null) return "no such track";
        List<TrackMeta> l = new ArrayList<>(d.song.tracks());
        l.replaceAll(t -> t.id().equals(track) ? edit.apply(t) : t);
        return commit(d, d.song.withTracks(l));
    }

    private String deleteTrack(Desk d, UUID track) {
        if (track == null || find(d.song, track) == null) return "no such track";
        String err = commit(d, d.song.withoutTrack(track));
        if (err == null) {
            tracks.evict(d.songId, track);
            deleteFiles(d.songId, track);
        }
        return err;
    }

    private String clear(Desk d) {
        abandon(d);
        List<TrackMeta> old = d.song.tracks();
        String err = commit(d, d.song.withTracks(List.of()));
        if (err == null) {
            tracks.evictSong(d.songId);
            for (TrackMeta t : old) deleteFiles(d.songId, t.id());
        }
        return err;
    }

    private String settings(Desk d, int bpm, int bars, boolean metronome) {
        Song s = d.song;
        if (bpm < SongLimits.MIN_BPM || bpm > SongLimits.MAX_BPM) return "bpm out of range";
        if (bars < SongLimits.MIN_BARS || bars > SongLimits.MAX_BARS) return "bars out of range";
        boolean timing = bpm != s.bpm() || bars != s.bars();
        if (timing && s.settingsLocked()) return "settings locked";
        Song next = s.withBpm(bpm).withBars(bars).withMetronome(metronome);
        if (next.loopSamples() > (long) limits.get().maxTrackSeconds() * Song.SAMPLE_RATE) return "loop longer than maxTrackSeconds";
        if (timing) abandon(d);   // 换了速度 / 长度，进行中的录音对不上了（可能恢复开始时刻，所以重新取 d.song）
        return commit(d, d.song.withBpm(bpm).withBars(bars).withMetronome(metronome));
    }

    // ───────────── 上传 ─────────────

    public String uploadBegin(Actor a, PlayerView v, TrackUploadBegin m, long now) {
        clock = now;
        if (!rates(a.id()).chunks.allow(now)) return RATE_LIMITED;
        if (uploads.containsKey(a.id())) return "upload already in flight";
        Desk d = v == null ? null : desks.get(new DeskKey(v.dim(), m.pos()));
        if (d == null || !a.id().equals(d.recorder)) return "not the recorder";
        // 状态机只在 tick 末尾推进：录音刚结束（或因时钟误差还差一点）就到的开始包，先把这台推进到上传阶段
        if (d.phase == RecordingPhase.RECORDING && now >= d.recordEnd - EARLY_UPLOAD_MS) {
            d.phase = RecordingPhase.UPLOADING;
            d.phaseStart = d.recordEnd;
            broadcast(d);
        }
        if (d.phase != RecordingPhase.UPLOADING) return "not uploading";
        String bad = checkBegin(d.song, m);
        if (bad != null) {
            fail(d, bad);
            return bad;
        }
        uploads.put(a.id(), new Upload(d, m,
                new ChunkAssembler(m.totalBytes(), SongPayloads.CHUNK_BYTES, m.sha256(), m.chunkCount(), m.totalBytes())));
        return null;
    }

    public String uploadChunk(Actor a, TrackUploadChunk m, long now) {
        if (!rates(a.id()).chunks.allow(now)) return RATE_LIMITED;
        Upload u = uploads.get(a.id());
        if (u == null || !u.begin().uploadId().equals(m.uploadId())) return "no such upload";
        Desk d = u.desk();
        if (desks.get(d.key) != d || d.phase != RecordingPhase.UPLOADING || !a.id().equals(d.recorder)) {
            uploads.remove(a.id());
            return "stale upload";
        }
        ChunkAssembler.Result r = u.assembler().accept(m.index(), m.data());
        return switch (r.kind()) {
            case OK -> null;
            case REJECTED -> {
                fail(d, r.reason());
                yield r.reason();
            }
            case DONE -> finish(a.id(), u);
        };
    }

    /** 开始上传时的全部校验（不含哈希，哈希在拼完后由 ChunkAssembler 校验）。null = 通过。 */
    private String checkBegin(Song s, TrackUploadBegin m) {
        String bad = checkLimits(s, m);
        if (bad != null) return bad;
        if (find(s, m.uploadId()) != null) return "track id already used";
        if (!skinOk(m.skinPng())) return "bad skin png";
        if (m.offset().length() > MAX_OFFSET) return "offset too far";
        return null;
    }

    /** 上限：单条（problem）+ 累计轨数 + 累计字节。 */
    private String checkLimits(Song s, TrackUploadBegin m) {
        SongLimits lim = limits.get();
        String p = m.problem(lim);
        if (p != null) return p;
        if (s.tracks().size() + 1 > lim.maxTracks()) return "track limit";
        if (s.totalBytes() + m.totalBytes() > lim.maxBytesPerSong()) return "song size limit";
        return null;
    }

    private String finish(UUID player, Upload u) {
        uploads.remove(player);
        Desk d = u.desk();
        TrackUploadBegin m = u.begin();
        byte[] all = u.assembler().result();
        int split = all.length - m.timelineLength();
        byte[] opus = Arrays.copyOfRange(all, 0, split);
        byte[] timeline = Arrays.copyOfRange(all, split, all.length);
        try {
            OpusTrackFile.decode(opus);
            Timeline.decode(timeline);
        } catch (IOException | RuntimeException e) {
            String why = "undecodable upload: " + e.getMessage();
            fail(d, why);
            return why;
        }
        String bad = checkLimits(d.song, m);   // 上传期间歌可能变了，再卡一次
        if (bad != null) {
            fail(d, bad);
            return bad;
        }
        TrackMeta meta = new TrackMeta(m.uploadId(), d.recorder, d.recorderName, m.sha256().toLowerCase(java.util.Locale.ROOT),
                all.length, m.samples(), 1f, false, false, m.offset(), m.yaw(), m.guitarId(), m.color(), m.strapColor(),
                m.strung(), m.skinPng(), m.skinTextures(), m.slimArms());
        Song next = d.song.withTrack(meta);
        try {
            store.writeTrack(d.songId, meta.id(), opus);
            store.writeTimeline(d.songId, meta.id(), timeline);
            store.save(next);
        } catch (RuntimeException e) {
            RiffCraft.LOG.warn("Cannot save track {} of song {}: {}", meta.id(), d.songId, e.toString());
            deleteFiles(d.songId, meta.id());   // 不留半条
            fail(d, "io error");
            return "io error";
        }
        d.song = next;
        UUID recorder = d.recorder;
        endTake(d);   // 成功：开录时定下的开始时刻保留
        links.cancel(recorder);   // 预留位用掉了
        broadcast(d);
        sendArm(recorder);
        publishPlaying();   // 音轨数变了
        RiffEvents.TRACK_RECORDED.post(new TrackRecordedEvent(levels.apply(d.key.dim()), d.key.pos(), d.songId,
                new RecordedTrack(meta.id(), meta.recorder(), meta.recorderName(), meta.samples()), meta.recorder()));
        milestone.accept(meta.recorder(), dev.riffcraft.guide.Milestones.TRACK_RECORDED);
        return null;
    }

    /** 皮肤：空，或 PNG 签名 + IHDR 宽 64、高 64 / 32，且 ≤ 16 KB。只看文件头，不解码图像。 */
    public static boolean skinOk(byte[] png) {
        if (png.length == 0) return true;
        if (png.length > MAX_SKIN_BYTES || png.length < 33) return false;   // 签名 8 + IHDR 块 25
        for (int i = 0; i < PNG_SIGNATURE.length; i++) if (png[i] != PNG_SIGNATURE[i]) return false;
        if (readInt(png, 8) != 13 || png[12] != 'I' || png[13] != 'H' || png[14] != 'D' || png[15] != 'R') return false;
        int w = readInt(png, 16), h = readInt(png, 20);
        return w == 64 && (h == 64 || h == 32);
    }

    private static int readInt(byte[] b, int p) {
        return ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
    }

    // ───────────── 下发音轨 ─────────────

    /** 回复 TrackDataBegin + 全部分块（见 {@link TrackServer}：缓存已校验的数据，10 秒内重复请求拒绝）。只服务来源 64 格内的玩家。 */
    public String trackRequest(Actor a, PlayerView v, TrackRequest r, long now) {
        if (!rates(a.id()).requests.allow(now)) return RATE_LIMITED;
        Desk d = bySong.get(r.songId());
        if (d == null) {
            // 唱机不进 bySong（同一张唱片可以在几台唱机里）：找 64 格内放着这张唱片的那台
            boolean any = false;
            for (Desk o : desks.values()) {
                if (o.kind != SongSource.PLAYER || !o.songId.equals(r.songId())) continue;
                any = true;
                if (within(o, v, NEAR_RANGE)) {
                    d = o;
                    break;
                }
            }
            if (d == null) return any ? "too far" : "no such song";
        }
        if (!within(d, v, NEAR_RANGE)) return "too far";
        TrackMeta t = find(d.song, r.trackId());
        if (t == null) return "no such track";
        return tracks.serve(a.id(), d.store, d.songId, t, now, out::send);
    }

    // ───────────── tick / 下线 ─────────────

    /** 推进录音状态机，检查作废条件，给新走近的玩家补发状态。players 返回 null 表示不在线。 */
    /** 孤立歌的清理间隔：一天（服务器开着不重启也会清）。 */
    public static final long PURGE_INTERVAL_MS = 24L * 3600 * 1000;

    /** 测试用：换墙钟。 */
    void wallClock(Supplier<Instant> clock) { wallClock = clock; }

    public void tick(long now, Function<UUID, PlayerView> players) {
        clock = now;
        if (nextPurge == Long.MIN_VALUE) {
            nextPurge = now + PURGE_INTERVAL_MS;
        } else if (now >= nextPurge) {
            nextPurge = now + PURGE_INTERVAL_MS;
            try {
                store.purgeOrphans(wallClock.get(), limits.get().orphanDays());
            } catch (RuntimeException e) {
                RiffCraft.LOG.warn("Cannot purge orphaned songs: {}", e.toString());
            }
        }
        for (Desk d : new ArrayList<>(desks.values())) {
            advance(d, now, players);
            if (desks.get(d.key) == d) pushLamps(d);   // 区块载入后的第一次、以及没走 broadcast 的变化
        }
        if (nextHeartbeat == Long.MIN_VALUE) {
            nextHeartbeat = now + HEARTBEAT_MS;      // 第一次 tick 只定时，不发
        } else if (now >= nextHeartbeat) {
            nextHeartbeat = now + HEARTBEAT_MS;
            for (Desk d : desks.values()) broadcast(d);
        }
        if (now >= nextSync) {
            nextSync = now + SYNC_INTERVAL_MS;
            for (Desk d : desks.values()) syncNewcomers(d);
            tracks.prune(now);
        }
    }

    private void advance(Desk d, long now, Function<UUID, PlayerView> players) {
        if (d.phase == RecordingPhase.IDLE) return;
        PlayerView v = players.apply(d.recorder);
        if (v == null || !v.online()) {
            fail(d, "recorder disconnected");
            return;
        }
        if (d.phase == RecordingPhase.COUNT_IN || d.phase == RecordingPhase.RECORDING) {
            if (!within(d, v, RECORD_RANGE)) {
                fail(d, "recorder left the desk");
                return;
            }
            if (!links.linked(d.recorder).filter(d.key::equals).isPresent()) {
                fail(d, "recorder lost the desk link");   // 拔线 / 心跳丢了：这条作废，预留位保留
                return;
            }
            if (!v.playing()) {
                fail(d, "recorder stopped playing");
                return;
            }
        }
        boolean changed = false;
        if (d.phase == RecordingPhase.COUNT_IN && now >= d.recordStart) {
            d.phase = RecordingPhase.RECORDING;
            d.phaseStart = d.recordStart;
            changed = true;
        }
        if (d.phase == RecordingPhase.RECORDING && now >= d.recordEnd) {
            d.phase = RecordingPhase.UPLOADING;
            d.phaseStart = d.recordEnd;
            changed = true;
        }
        if (d.phase == RecordingPhase.UPLOADING && now >= d.recordEnd + UPLOAD_TIMEOUT_MS) {
            fail(d, "upload timed out");
            return;
        }
        if (changed) broadcast(d);
    }

    /** 玩家下线：清限速状态；他在录的那条立即作废。 */
    public void logout(UUID player) {
        rates.remove(player);
        uploads.remove(player);
        tracks.forget(player);
        links.forget(player);
        armSent.remove(player);
        for (Desk d : desks.values()) if (player.equals(d.recorder)) fail(d, "recorder disconnected");
    }

    // ───────────── 内部工具 ─────────────

    private Rates rates(UUID player) { return rates.computeIfAbsent(player, k -> new Rates()); }

    private static boolean within(Desk d, PlayerView v, double range) {
        return v != null && v.online() && v.dim().equals(d.key.dim()) && v.pos().distanceToSqr(d.key.center()) <= range * range;
    }

    private static TrackMeta find(Song s, UUID track) {
        for (TrackMeta t : s.tracks()) if (t.id().equals(track)) return t;
        return null;
    }

    /** 保存并换上新歌；保存失败时保持旧歌，返回原因。唱机不落盘：快照不可变，开始时刻只在内存里（F11）。 */
    private String commit(Desk d, Song next) {
        if (d.kind == SongSource.PLAYER) {
            long before = d.song.startedAtServerMs();
            d.song = next;
            playbackChanged(d, before);
            return null;
        }
        try {
            store.save(next);
        } catch (RuntimeException e) {
            RiffCraft.LOG.warn("Cannot save song {}: {}", d.songId, e.toString());
            return "io error";
        }
        long before = d.song.startedAtServerMs();
        d.song = next;
        playbackChanged(d, before);
        return null;
    }

    /** 歌换了之后：开始时刻变了就发 SONG_PLAYBACK；重建在放快照（歌名、音轨数也可能变了）。before = 换之前的开始时刻。 */
    private void playbackChanged(Desk d, long before) {
        publishPlaying();
        long now = d.song.startedAtServerMs();
        if (now != before && (now >= 0 || before >= 0)) postPlayback(d, now >= 0, Math.max(-1, now));
    }

    /** 录音台被拆（转孤立）：在放的话算停止。 */
    private void playbackGone(Desk d) {
        publishPlaying();
        if (d.song.startedAtServerMs() >= 0) postPlayback(d, false, -1);
    }

    private void postPlayback(Desk d, boolean on, long startedAt) {
        RiffEvents.SONG_PLAYBACK.post(new SongPlaybackEvent(levels.apply(d.key.dim()), d.key.pos(), d.kind, d.songId, on, startedAt));
    }

    private void publishPlaying() {
        List<PlayingSong> l = new ArrayList<>();
        for (Desk d : desks.values()) {
            Song s = d.song;
            if (s.startedAtServerMs() < 0) continue;
            l.add(new PlayingSong(d.key.dim(), d.key.pos(), d.kind, s.id(), s.name(), s.bpm(), s.bars(), s.startedAtServerMs(),
                    s.loopSamples(), s.tracks().size()));
        }
        l.sort(Comparator.comparing(PlayingSong::dimension).thenComparing(PlayingSong::pos));
        playing = List.copyOf(l);
    }

    private void deleteFiles(UUID song, UUID track) {
        try {
            store.deleteTrack(song, track);
        } catch (RuntimeException e) {
            RiffCraft.LOG.warn("Cannot delete track {} of song {}: {}", track, song, e.toString());
        }
    }

    /** 放弃进行中的这条（不广播）：若开录时为对齐改了开始时刻、且之后没人动过，恢复原来的（例如原本停着）。 */
    private void abandon(Desk d) {
        if (d.restore && d.song.startedAtServerMs() == d.takeStartedAt) commit(d, d.song.withStartedAt(d.restoreStartedAt));
        endTake(d);
    }

    /** 回到空闲（不广播），丢掉这台录音台上进行中的上传。 */
    private void endTake(Desk d) {
        d.restore = false;
        d.phase = RecordingPhase.IDLE;
        d.recorder = null;
        d.recorderName = "";
        d.phaseStart = -1;
        uploads.values().removeIf(u -> u.desk() == d);
    }

    /** 预备拍 / 录音中依赖当前走带时刻；停止或回到开头会打乱它，进行中的这条作废。上传中的已经录完，不受影响。 */
    private void abandonIfTiming(Desk d) {
        if (d.phase == RecordingPhase.COUNT_IN || d.phase == RecordingPhase.RECORDING) abandon(d);
    }

    private void fail(Desk d, String why) {
        RiffCraft.LOG.debug("Recording at {} abandoned: {}", d.key, why);
        abandon(d);
        broadcast(d);
    }

    private SongState state(Desk d) {
        return new SongState(d.key.pos(), d.song, d.recorder, d.phase.wire(), d.phase == RecordingPhase.IDLE ? -1 : d.phaseStart,
                limits.get(), d.kind, d.yawDelta);
    }

    /** 录音阶段 → 方块状态 rec。 */
    static DeskRec lampRec(RecordingPhase phase) {
        return switch (phase) {
            case IDLE -> DeskRec.OFF;
            case COUNT_IN -> DeskRec.COUNT_IN;
            case RECORDING -> DeskRec.RECORDING;
            case UPLOADING -> DeskRec.UPLOADING;
        };
    }

    /** 灯和上次写成的不一样才报；没写成（跳过或出错）不记下，下一次 broadcast / tick 再试。 */
    private void pushLamps(Desk d) {
        boolean playing = d.song.startedAtServerMs() >= 0;
        DeskRec rec = lampRec(d.phase);
        if (d.lampPlaying != null && d.lampPlaying == playing && d.lampRec == rec) return;
        boolean written;
        try {
            written = lamps.set(d.key, playing, rec);
        } catch (RuntimeException e) {
            RiffCraft.LOG.debug("Cannot update lamps of desk {} (will retry): {}", d.key, e.toString());
            written = false;
        }
        if (written) {
            d.lampPlaying = playing;
            d.lampRec = rec;
        }
    }

    private void broadcast(Desk d) {
        pushLamps(d);
        Collection<UUID> near = out.nearby(d.key);
        if (!near.isEmpty()) {
            SongState st = state(d);
            for (UUID p : near) out.send(p, st);
            if (d.kind == SongSource.PLAYER) {
                SongPayloads.PlayerOffsets po = offsetsOf(d);
                for (UUID p : near) out.send(p, po);
            }
        }
        d.seen = new HashSet<>(near);
        for (UUID p : links.reservedPlayers(d.key)) sendArm(p);   // 录音阶段变了：有预留位的人的点跟着变
    }

    /** 玩家自己的预留位状态；busyByOther = 这台录音台上别人在录。 */
    private SongPayloads.ArmState armOf(UUID p) {
        DeskKey k = links.reservation(p).orElse(null);
        if (k == null) return SongPayloads.ArmState.NONE;
        Desk d = desks.get(k);
        boolean busy = d != null && d.phase != RecordingPhase.IDLE && d.recorder != null && !d.recorder.equals(p);
        return new SongPayloads.ArmState(k.pos(), true, busy);
    }

    /** 状态和上次发的不一样才发。 */
    private void sendArm(UUID p) {
        SongPayloads.ArmState now = armOf(p);
        if (now.equals(armSent.getOrDefault(p, SongPayloads.ArmState.NONE))) return;
        if (now.equals(SongPayloads.ArmState.NONE)) armSent.remove(p); else armSent.put(p, now);
        out.send(p, now);
    }

    /** 玩家的接入 / 预留位表（测试直接用它建立接入状态）。 */
    public DeskLinks links() { return links; }

    /** 测试用：把接入心跳的时钟拨到 now（真服务器里每个入口都会自己更新）。 */
    void clock(long now) { clock = now; }

    /**
     * 处理一条接入声明（调用方已把 pos 解析成录音台主格的 key，并检查了方块是录音台）。
     * holdingGuitar = 玩家手持吉他（副手或主手）。HEARTBEAT 要在 RECORD_RANGE 内且手持吉他。
     * @return null = 接受；否则拒绝原因。
     */
    public String deskLink(Actor a, PlayerView v, boolean holdingGuitar, DeskKey key, SongPayloads.LinkOp op, long now) {
        clock = now;
        if (!rates(a.id()).links.allow(now)) return RATE_LIMITED;
        return applyLink(a, v, holdingGuitar, key, op, now);
    }

    /**
     * 真服务器的入口：先限速，再看客户端给的位置离玩家够不够近（RECORD_RANGE + 1）、区块是否已载入，
     * 通过后才 resolve（读方块状态，可能触发区块加载，所以必须在前面几步之后）。resolve 返回 null = 不是录音台。
     */
    public String deskLinkAt(Actor a, PlayerView v, boolean holdingGuitar, BlockPos pos, java.util.function.BooleanSupplier loaded,
                             Function<BlockPos, DeskKey> resolve, SongPayloads.LinkOp op, long now) {
        clock = now;
        if (!rates(a.id()).links.allow(now)) return RATE_LIMITED;
        // 断开 / 取消只释放发包人自己的状态：不看客户端给的位置，也不读方块（传送、换维度后照样能释放）
        if (op == SongPayloads.LinkOp.DISCONNECT) return applyLink(a, v, holdingGuitar, null, op, now);
        if (op == SongPayloads.LinkOp.CANCEL) return applyLink(a, v, holdingGuitar, links.reservation(a.id()).orElse(null), op, now);
        if (v == null || !v.online()) return "offline";
        double r = RECORD_RANGE + 1;
        if (v.pos().distanceToSqr(Vec3.atCenterOf(pos)) > r * r) return "too far to link";
        if (!loaded.getAsBoolean()) return "not loaded";
        DeskKey key = resolve.apply(pos);
        if (key == null) return "not a desk";
        return applyLink(a, v, holdingGuitar, key, op, now);
    }

    private String applyLink(Actor a, PlayerView v, boolean holdingGuitar, DeskKey key, SongPayloads.LinkOp op, long now) {
        if (v == null || !v.online()) return "offline";
        switch (op) {
            case HEARTBEAT -> {
                if (!holdingGuitar) return "no guitar";
                if (!v.dim().equals(key.dim()) || v.pos().distanceToSqr(key.center()) > RECORD_RANGE * RECORD_RANGE) return "too far to link";
                if (links.link(a.id(), key)) milestone.accept(a.id(), dev.riffcraft.guide.Milestones.DESK_CONNECTED);
                return null;
            }
            case DISCONNECT -> {
                links.unlink(a.id());
                return null;
            }
            case RESERVE -> {
                Desk d = desks.get(key);
                if (d == null) return "no desk";
                if (d.kind == SongSource.PLAYER) return READ_ONLY;
                // 服务器自己查录制权限：客户端的灯只是提示，不能靠它挡人
                if (!SongPermissions.allowed(d.song, a.id(), a.op(), Op.RECORD, null)) {
                    sendArm(a.id());
                    return "denied";
                }
                String r = links.reserve(a.id(), key, d.song.tracks().size(), limits.get().maxTracks());
                sendArm(a.id());
                return r;
            }
            case CANCEL -> {
                Desk d = desks.get(key);
                if (d != null && a.id().equals(d.recorder)
                        && (d.phase == RecordingPhase.COUNT_IN || d.phase == RecordingPhase.RECORDING)) {
                    fail(d, "recorder cancelled the reservation");   // 进行中的这条先作废
                }
                links.cancel(a.id());
                sendArm(a.id());
                return null;
            }
        }
        return null;
    }

    private void syncNewcomers(Desk d) {
        Collection<UUID> near = out.nearby(d.key);
        SongState st = null;
        for (UUID p : near) {
            if (d.seen.contains(p)) continue;
            if (st == null) st = state(d);
            out.send(p, st);
            if (d.kind == SongSource.PLAYER) out.send(p, offsetsOf(d));
        }
        d.seen = new HashSet<>(near);
    }

    /** 去掉原版格式码（§ 加后面一个字符）和控制字符，截到 max 个 char（不拆代理对）。 */
    public static String sanitize(String s, int max) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(Math.min(s.length(), max));
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§') {
                i++;
                continue;
            }
            if (Character.isISOControl(c)) continue;
            b.append(c);
        }
        if (b.length() > max) {
            int cut = max;
            if (Character.isHighSurrogate(b.charAt(cut - 1))) cut--;
            b.setLength(cut);
        }
        return b.toString();
    }

    // ───────────── 服务器接线（薄适配层） ─────────────

    private static volatile SongService instance;

    /** 当前服务器的服务；服务器没在运行时为 null。 */
    public static SongService get() { return instance; }

    /** 服务器启动（世界载入、方块实体登记之前）时调用。 */
    public static void start(MinecraftServer server) {
        Path root = server.getWorldPath(LevelResource.ROOT).resolve("data/riffcraft/songs");
        SongStore store = new SongStore(root);
        try {
            store.purgeOrphans(Instant.now());
        } catch (RuntimeException e) {
            RiffCraft.LOG.warn("Cannot purge orphaned songs: {}", e.toString());
        }
        SongService s = new SongService(store, SongLimits::fromConfig, new ServerBroadcaster(server), dim -> levelOf(server, dim));
        s.milestone = (id, mid) -> {   // 光盘服务装不上时，录音/乐队里程碑照样发
            ServerPlayer sp = server.getPlayerList().getPlayer(id);
            if (sp != null) dev.riffcraft.guide.Milestones.grant(sp, mid);
        };
        s.lamps((key, playing, rec) -> setLamps(levelOf(server, key.dim()), key.pos(), playing, rec));
        s.overridesSink((key, o) -> {   // 站位覆盖存进唱机方块实体
            ServerLevel l = levelOf(server, key.dim());
            if (l != null && l.isLoaded(key.pos()) && l.getBlockEntity(key.pos()) instanceof RecordPlayerBlockEntity be) be.overrides(o);
        });
        try {
            s.discs = new DiscStore(server.getWorldPath(LevelResource.ROOT).resolve("data/riffcraft/discs"));
            DiscService discService = new DiscService(s, s.discs, id -> PlayerDiscHands.of(server.getPlayerList().getPlayer(id)),
                    key -> deskFacing(levelOf(server, key.dim()), key.pos()), new dev.riffcraft.jam.disc.DiscTransfers(),
                    (key, active, progress) -> dev.riffcraft.block.DiscBurnerBlock.setLamps(levelOf(server, key.dim()), key.pos(), active, progress),
                    SongLimits::fromConfig, dev.riffcraft.jam.disc.DiscConfig::fromConfig,
                    new dev.riffcraft.jam.disc.ImportQuota(server.getWorldPath(LevelResource.ROOT).resolve("data/riffcraft/import-quota.json"),
                            Instant::now, java.time.ZoneId.systemDefault()));
            discService.sender((id, msg) -> {
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                var net = dev.riffcraft.platform.Platform.get().network();
                if (p != null && net.canSend(p, msg.type())) net.sendToPlayer(p, msg);
            });
            discService.burnerPresent(key -> {   // 导入途中刻录机被拆就作废；区块没载入当作还在（不因为卸载而误杀）
                ServerLevel l = levelOf(server, key.dim());
                if (l == null || !l.isLoaded(key.pos())) return true;
                BlockState st = l.getBlockState(key.pos());
                return st.getBlock() instanceof dev.riffcraft.block.DiscBurnerBlock && st.getValue(dev.riffcraft.block.DiscBurnerBlock.CELL) == 0;
            });
            discService.milestone(s.milestone);
            s.burnHook(discService::burn);
            s.discService = discService;
            dev.riffcraft.jam.disc.DiscServerSink.install(discService);
        } catch (RuntimeException e) {   // 清 .staging 失败等：刻录不可用，录音台照常
            RiffCraft.LOG.error("Cannot open disc store; burning is disabled: {}", e.toString());
        }
        instance = s;
        SongServerSink.install(s);
    }

    /**
     * 服务器停止：每台录音台进行中的那一条作废。开录时为对齐改过开始时刻的（原本停着的歌），恢复原样并落盘——
     * 否则停着的歌会以"在放"存下来，重启后自己放起来。
     */
    public void shutdown() {
        for (Desk d : desks.values()) if (d.phase != RecordingPhase.IDLE) abandon(d);
        uploads.clear();
    }

    public static void stop() {
        SongService s = instance;
        if (s != null) s.shutdown();   // 先落盘再丢掉实例
        instance = null;
        SongServerSink.install(null);
        dev.riffcraft.jam.disc.DiscServerSink.install(null);
    }

    public static void serverTick(MinecraftServer server) {
        SongService s = instance;
        if (s == null) return;
        long now = nowMs();
        Function<UUID, PlayerView> players = id -> viewOf(server.getPlayerList().getPlayer(id));
        s.tick(now, players);
        if (s.discService != null) s.discService.tick(now, players);   // 刻录机导出：每人每 tick 1 块
    }

    /**
     * 真正的换灯：主格已加载、确实是录音台主格、值不同才 setBlock（只通知客户端，不触发邻居更新）。
     * 同一方块换状态不会换掉方块实体，也不会让歌转孤立（{@code RecordingDeskBlock.onRemove} 只认换了方块）。
     */
    private static boolean setLamps(ServerLevel level, BlockPos main, boolean playing, DeskRec rec) {
        if (level == null || !level.isLoaded(main)) return false;
        BlockState st = level.getBlockState(main);
        BlockState next = lampState(st, playing, rec);
        if (next == null) return false;
        if (next != st) level.setBlock(main, next, Block.UPDATE_CLIENTS);
        // 唱机的"在放"也记进方块实体（存档用：红石停掉的唱机重载后仍停着）
        if (level.getBlockEntity(main) instanceof RecordPlayerBlockEntity be) be.playingChanged(playing);
        return true;
    }

    /**
     * 灯要写成的方块状态：录音台主格（playing + rec）、唱机主格（只有 playing，rec 忽略）；值没变时原样返回同一个状态。
     * 不是这两种主格时返回 null（没写成）。
     */
    static BlockState lampState(BlockState st, boolean playing, DeskRec rec) {
        if (st.getBlock() instanceof RecordingDeskBlock) {
            if (st.getValue(RecordingDeskBlock.CELL) != 0) return null;
            return st.setValue(RecordingDeskBlock.PLAYING, playing).setValue(RecordingDeskBlock.REC, rec);
        }
        if (st.getBlock() instanceof RecordPlayerBlock) {
            if (st.getValue(RecordPlayerBlock.CELL) != 0) return null;
            return st.setValue(RecordPlayerBlock.PLAYING, playing);
        }
        return null;
    }

    /** 录音台主格的朝向（刻录时写进快照）；读不到时按朝北。 */
    private static Direction deskFacing(ServerLevel level, BlockPos main) {
        if (level == null || !level.isLoaded(main)) return Direction.NORTH;
        BlockState st = level.getBlockState(main);
        return st.getBlock() instanceof RecordingDeskBlock ? st.getValue(RecordingDeskBlock.FACING) : Direction.NORTH;
    }

    /** 服务器单调时钟（毫秒）。 */
    public static long nowMs() { return System.nanoTime() / 1_000_000L; }

    static String dimOf(Level level) { return level.dimension().location().toString(); }

    private static ServerLevel levelOf(MinecraftServer server, String dim) {
        for (ServerLevel l : server.getAllLevels()) if (dimOf(l).equals(dim)) return l;
        return null;
    }

    private static PlayerView viewOf(ServerPlayer p) {
        if (p == null) return null;
        int[] st = StringWear.state(p.getUUID());
        boolean playing = st != null && st[0] == 1 && LiveAudioRelay.heldOk(p) && !p.isSpectator() && p.isAlive();
        return new PlayerView(dimOf(p.level()), p.position(), playing, !p.hasDisconnected());
    }

    private static Actor actorOf(ServerPlayer p) {
        return new Actor(p.getUUID(), p.getGameProfile().getName(), p.hasPermissions(2));
    }

    private static void logRejected(String what, ServerPlayer p, String why) {
        if (why != null) RiffCraft.LOG.debug("Rejected {} from {}: {}", what, p.getGameProfile().getName(), why);
    }

    @Override public void onCommand(SongCommand msg, ServerPlayer p) {
        logRejected("song command " + msg.op(), p, command(actorOf(p), viewOf(p), msg, nowMs()));
    }

    @Override public void onUploadBegin(TrackUploadBegin msg, ServerPlayer p) {
        logRejected("track upload", p, uploadBegin(actorOf(p), viewOf(p), msg, nowMs()));
    }

    @Override public void onUploadChunk(TrackUploadChunk msg, ServerPlayer p) {
        logRejected("upload chunk", p, uploadChunk(actorOf(p), msg, nowMs()));
    }

    @Override public void onMoveProjection(SongPayloads.MoveProjection msg, ServerPlayer p) {
        var level = p.serverLevel();
        logRejected("move projection", p, moveAt(actorOf(p), viewOf(p), msg, () -> level.isLoaded(msg.pos()),
                pos -> targetAt(level, pos), nowMs()));
    }

    @Override public void onEjectDisc(SongPayloads.EjectDisc msg, ServerPlayer p) {
        var level = p.serverLevel();
        logRejected("eject disc", p, ejectAt(actorOf(p), viewOf(p), msg.pos(), p.isSpectator(), () -> level.isLoaded(msg.pos()),
                () -> level.mayInteract(p, msg.pos()), pos -> targetAt(level, pos), t -> RecordPlayerBlock.ejectTo(level, t.key().pos(), p), nowMs()));
    }

    /** pos 处的录音台 / 唱机（解析到主格）；别的方块返回 null。 */
    private static Target targetAt(ServerLevel level, BlockPos pos) {
        BlockState st = level.getBlockState(pos);
        if (st.getBlock() instanceof RecordPlayerBlock) {
            BlockPos main = RecordPlayerBlock.main(st, pos);
            BlockState ms = level.getBlockState(main);
            return new Target(DeskKey.of(level, main), ms.getBlock() instanceof RecordPlayerBlock ? ms.getValue(RecordPlayerBlock.FACING) : Direction.NORTH, true);
        }
        if (st.getBlock() instanceof RecordingDeskBlock) {
            BlockPos main = RecordingDeskBlock.main(st, pos);
            return new Target(DeskKey.of(level, main), deskFacing(level, main), false);
        }
        return null;
    }

    @Override public void onDeskLink(SongPayloads.DeskLink msg, ServerPlayer p) {
        var level = p.level();
        logRejected("desk link " + msg.op(), p, deskLinkAt(actorOf(p), viewOf(p), holdsGuitar(p), msg.pos(),
                () -> level.isLoaded(msg.pos()),
                pos -> {
                    BlockState st = level.getBlockState(pos);
                    return st.getBlock() instanceof RecordingDeskBlock ? DeskKey.of(level, RecordingDeskBlock.main(st, pos)) : null;
                }, msg.op(), nowMs()));
    }

    /** 副手或主手拿着吉他。 */
    private static boolean holdsGuitar(ServerPlayer p) {
        return p.getOffhandItem().getItem() instanceof dev.riffcraft.item.GuitarItem
                || p.getMainHandItem().getItem() instanceof dev.riffcraft.item.GuitarItem;
    }

    @Override public void onTrackRequest(TrackRequest msg, ServerPlayer p) {
        logRejected("track request", p, trackRequest(actorOf(p), viewOf(p), msg, nowMs()));
    }

    /** 真服务器的发包出口：同维度、64 格内、客户端有录音台频道的玩家。 */
    private record ServerBroadcaster(MinecraftServer server) implements Broadcaster {
        @Override public Collection<UUID> nearby(DeskKey desk) {
            ServerLevel level = levelOf(server, desk.dim());
            if (level == null) return List.of();
            Vec3 c = desk.center();
            var net = Platform.get().network();
            List<UUID> out = new ArrayList<>();
            for (ServerPlayer p : level.players()) {
                if (p.position().distanceToSqr(c) <= NEAR_RANGE * NEAR_RANGE && net.canSend(p, SongState.TYPE)) out.add(p.getUUID());
            }
            return out;
        }

        @Override public void send(UUID player, CustomPacketPayload msg) {
            ServerPlayer p = server.getPlayerList().getPlayer(player);
            var net = Platform.get().network();
            if (p != null && net.canSend(p, msg.type())) net.sendToPlayer(p, msg);
        }
    }
}
