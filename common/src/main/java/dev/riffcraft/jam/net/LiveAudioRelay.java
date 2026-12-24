package dev.riffcraft.jam.net;

import dev.riffcraft.RiffCraft;
import dev.riffcraft.ServerConfig;
import dev.riffcraft.net.StringWear;
import dev.riffcraft.platform.Platform;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务器转发实时音频：校验 → 限速 → 选出收听者 → 逐个发送。
 * 判定与选人都是不依赖 Minecraft 的纯逻辑（{@link State#admit}、{@link #select}），可单测。
 */
public final class LiveAudioRelay {
    private LiveAudioRelay() {}

    /** 丢包原因。 */
    public enum Drop { DISABLED, NOT_PLAYING, SPECTATOR_OR_DEAD, RATE_LIMITED }

    public record Pos(double x, double y, double z) {
        double distSqr(Pos o) {
            double dx = x - o.x, dy = y - o.y, dz = z - o.z;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    /** 候选收听者：id 自定（测试里随便给，服务器里是实体 id）；tracking = 正在追踪发送者。 */
    public record Candidate(int id, String levelKey, Pos pos, boolean tracking) {}

    /**
     * 在同维度、正在追踪发送者、距离 ≤ range（三维，含边界）的候选里，排除发送者自己。
     * 服务器里"追踪"用区块视野近似，是实体追踪的超集（约宽松 16 格，隐身类模组仍可能收到）——J1 已知限制。
     */
    public static List<Candidate> select(Pos senderPos, String senderLevelKey, int senderId, List<Candidate> candidates, double range) {
        return select(senderPos, senderLevelKey, senderId, candidates, range, List.of(), (l, s) -> true, Integer.MAX_VALUE);
    }

    /** 每个收听者最多收到这么多路（最近的活跃发送者）。客户端也只混最近的 8 路（RemoteVoices.MAX_MIXED）。 */
    public static final int MAX_SENDERS_PER_LISTENER = 8;

    /** 最近 1 秒内有包被放行的发送者（id 同 Candidate）。 */
    public record Sender(int id, String levelKey, Pos pos) {}

    /** 收听者是否在追踪某个发送者（服务器里用区块视野近似）。 */
    @FunctionalInterface
    public interface Tracks {
        boolean tracks(int listenerId, int senderId);
    }

    /**
     * 同上，再加每个收听者的上限：对收听者 c，比当前发送者更近的活跃发送者（同维度、在 c 的 range 内、c 在追踪它，
     * 距离相同时 id 小的算更近）已经有 {@code cap} 个，就不发给 c。不分配（除了结果列表），O(收听者 × 活跃发送者)。
     */
    public static List<Candidate> select(Pos senderPos, String senderLevelKey, int senderId, List<Candidate> candidates, double range,
                                         List<Sender> active, Tracks tracks, int cap) {
        double r2 = range * range;
        List<Candidate> out = new ArrayList<>();
        for (int ci = 0, cn = candidates.size(); ci < cn; ci++) {
            Candidate c = candidates.get(ci);
            if (c.id() == senderId || !c.tracking() || !c.levelKey().equals(senderLevelKey)) continue;
            double d2 = c.pos().distSqr(senderPos);
            if (d2 > r2) continue;
            int closer = 0;
            for (int ai = 0, an = active.size(); ai < an && closer < cap; ai++) {
                Sender a = active.get(ai);
                if (a.id() == senderId || a.id() == c.id() || !a.levelKey().equals(c.levelKey())) continue;
                double a2 = a.pos().distSqr(c.pos());
                if (a2 > r2 || a2 > d2 || (a2 == d2 && a.id() > senderId)) continue;
                if (tracks.tracks(c.id(), a.id())) closer++;
            }
            if (closer < cap) out.add(c);
        }
        return out;
    }

    /** 每个包的固定开销（防止用 1 字节小帧刷包率）。 */
    public static final int PACKET_OVERHEAD = 32;
    public static final int MAX_PACKETS_PER_SECOND = 60;

    /** 与弦磨损同一套服务器端演奏规则：副手吉他、主手拨片、吉他上了弦。 */
    public static boolean heldOk(boolean mainIsPick, boolean mainIsGuitar, boolean offIsGuitar, boolean offStrung) {
        return dev.riffcraft.client.play.PlayRules.check(mainIsPick, mainIsGuitar, offIsGuitar, offStrung)
                == dev.riffcraft.client.play.PlayRules.Verdict.OK;
    }

    public static boolean heldOk(ServerPlayer p) {
        return heldOk(p.getMainHandItem().getItem() instanceof dev.riffcraft.item.PickItem,
                p.getMainHandItem().getItem() instanceof dev.riffcraft.item.GuitarItem,
                p.getOffhandItem().getItem() instanceof dev.riffcraft.item.GuitarItem,
                dev.riffcraft.item.GuitarItem.strung(p.getOffhandItem()));
    }

    /** 每个玩家一份：1 秒滑动窗口字节预算 + 丢包计数/日志节流。 */
    public static final class State {
        private static final int BUCKETS = 20;                 // 窗口 1000 ms，每格 50 ms
        private static final long BUCKET_MS = 50;
        private final long[] bucketStart = new long[BUCKETS];
        private final int[] bucketBytes = new int[BUCKETS];
        private final int[] bucketPackets = new int[BUCKETS];
        private int dropped;
        private int droppedAtLastLog;
        private long lastLogMs = Long.MIN_VALUE;

        /**
         * @param nowMs 必须是单调时钟（System.nanoTime()/1e6），墙钟被调时不会重置预算。
         *              每个包按 bytes + {@value #PACKET_OVERHEAD} 计费，且每秒最多 {@value #MAX_PACKETS_PER_SECOND} 个包（正常是 25）。
         * @return null = 放行（并记入预算）；否则是丢弃原因（已计数）。 */
        public synchronized Drop admit(long nowMs, int bytes, boolean enabled, boolean playing, boolean spectatorOrDead, int maxBytesPerSecond) {
            Drop d = !enabled ? Drop.DISABLED
                    : !playing ? Drop.NOT_PLAYING
                    : spectatorOrDead ? Drop.SPECTATOR_OR_DEAD
                    : null;
            if (d == null) {
                int used = 0, packets = 0;
                int cost = bytes + PACKET_OVERHEAD;
                for (int i = 0; i < BUCKETS; i++) {
                    if (nowMs - bucketStart[i] < BUCKETS * BUCKET_MS && nowMs >= bucketStart[i]) {
                        used += bucketBytes[i];
                        packets += bucketPackets[i];
                    }
                }
                if (used + cost > maxBytesPerSecond || packets + 1 > MAX_PACKETS_PER_SECOND) {
                    d = Drop.RATE_LIMITED;
                } else {
                    long slotStart = nowMs - Math.floorMod(nowMs, BUCKET_MS);
                    int i = (int) Math.floorMod(slotStart / BUCKET_MS, (long) BUCKETS);
                    if (bucketStart[i] != slotStart) { bucketStart[i] = slotStart; bucketBytes[i] = 0; bucketPackets[i] = 0; }
                    bucketBytes[i] += cost;
                    bucketPackets[i]++;
                }
            }
            if (d != null) dropped++;
            return d;
        }

        public synchronized int dropped() { return dropped; }

        /** 每分钟最多返回一次 true（调用方据此打一条 debug 日志）。 */
        public synchronized boolean shouldLog(long nowMs) {
            if (lastLogMs != Long.MIN_VALUE && nowMs - lastLogMs < 60_000) return false;
            lastLogMs = nowMs;
            return true;
        }

        synchronized int takeDroppedSinceLog() {
            int n = dropped - droppedAtLastLog;
            droppedAtLastLog = dropped;
            return n;
        }
    }

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();

    /** 活跃发送者（只在服务器主线程里碰）：最近一次被放行的包的位置与时间。 */
    private static final class Active {
        final UUID uuid;
        final int id;
        Sender sender;
        long lastMs;

        Active(UUID uuid, int id) { this.uuid = uuid; this.id = id; }
    }

    private static final long ACTIVE_MS = 1000;
    private static final List<Active> ACTIVE = new ArrayList<>();
    /** 每个服务器 tick 重建一次的快照（同一 tick 内的包共用，不再分配；有人新加入/离开时立即重建）。 */
    private static List<Sender> activeSnapshot = List.of();
    private static long snapshotTick = Long.MIN_VALUE;
    private static boolean activeDirty;

    private static void noteActive(ServerPlayer from, String levelKey, long nowMs) {
        Active a = null;
        for (Active x : ACTIVE) if (x.uuid.equals(from.getUUID())) { a = x; break; }
        if (a == null || a.id != from.getId()) {
            if (a != null) ACTIVE.remove(a);
            a = new Active(from.getUUID(), from.getId());
            ACTIVE.add(a);
            activeDirty = true;
        }
        if (a.sender == null) activeDirty = true;
        a.sender = new Sender(from.getId(), levelKey, new Pos(from.getX(), from.getY(), from.getZ()));   // 快照每 tick 才取一次新位置
        a.lastMs = nowMs;
    }

    private static List<Sender> activeSenders(long tick, long nowMs) {
        if (tick == snapshotTick && !activeDirty) return activeSnapshot;
        snapshotTick = tick;
        activeDirty = false;
        ACTIVE.removeIf(a -> nowMs - a.lastMs > ACTIVE_MS);
        List<Sender> l = new ArrayList<>(ACTIVE.size());
        for (Active a : ACTIVE) if (a.sender != null) l.add(a.sender);
        activeSnapshot = l;
        return l;
    }

    public static State state(UUID id) { return STATES.computeIfAbsent(id, k -> new State()); }

    /** 玩家下线时清掉限速状态。 */
    public static void forget(UUID id) {
        STATES.remove(id);
        if (ACTIVE.removeIf(a -> a.uuid.equals(id))) activeDirty = true;
    }

    /**
     * 服务端处理函数（主线程）。收听者 = 同维度、对方区块视野包含发送者所在区块、且距离 ≤ range 的玩家。
     * 注意：区块视野是实体追踪的超集，可能比真实追踪宽松约 16 格；隐身类模组下对方仍可能收到音频。这是 J1 已知限制。
     * 只发给有 live_audio_down 频道的玩家（0.1.0 客户端没有），且每个收听者只收最近的 {@value #MAX_SENDERS_PER_LISTENER} 个活跃发送者。
     */
    public static void onPacket(LiveAudioPayload.LiveAudioUp p, ServerPlayer from) {
        long now = System.nanoTime() / 1_000_000L;     // 单调时钟
        int bytes = 0;
        for (byte[] f : p.frames()) bytes += f.length;
        int[] st = StringWear.state(from.getUUID());
        boolean enabled = ServerConfig.LIVE_AUDIO_ENABLED.get();
        boolean playing = st != null && st[0] == 1 && heldOk(from);
        boolean specOrDead = from.isSpectator() || !from.isAlive();
        // 只有通过前置检查才为玩家新建状态；丢弃路径只查不建，下线后迟到的包不会留下状态
        State s = enabled && playing && !specOrDead ? state(from.getUUID()) : STATES.get(from.getUUID());
        if (s == null) return;
        Drop d = s.admit(now, bytes, enabled, playing, specOrDead, ServerConfig.LIVE_AUDIO_MAX_BPS.get());
        if (d != null) {
            if (s.shouldLog(now)) {
                RiffCraft.LOG.debug("Dropped live audio from {} ({}); {} dropped since last report", from.getGameProfile().getName(), d, s.takeDroppedSinceLog());
            }
            return;
        }
        noteActive(from, from.serverLevel().dimension().location().toString(), now);
        var down = new LiveAudioPayload.LiveAudioDown(from.getId(), p.seq(), p.streamEpoch(), p.frames());
        for (ServerPlayer r : recipients(from, now)) Platform.get().network().sendToPlayer(r, down);
        // 测试钩子（服务器 JVM 上 -Driffcraft.test.loopback=true）：也发回给发送者自己，单客户端测端到端延迟
        if (dev.riffcraft.platform.DevHooks.INSTANCE.serverLoopback() && Platform.get().network().canSend(from, LiveAudioPayload.LiveAudioDown.TYPE))
            Platform.get().network().sendToPlayer(from, down);
    }

    private static List<ServerPlayer> recipients(ServerPlayer from, long nowMs) {
        var level = from.serverLevel();
        String key = level.dimension().location().toString();
        var chunk = from.chunkPosition();
        var net = Platform.get().network();
        List<ServerPlayer> players = level.players();
        List<ServerPlayer> candPlayers = new ArrayList<>(players.size());
        List<Candidate> cands = new ArrayList<>(players.size());
        for (ServerPlayer o : players) {
            // 0.1.0 的客户端没有这个频道：不发（NeoForge 上它是可选频道，Fabric 上本来就可选）
            if (o != from && !net.canSend(o, LiveAudioPayload.LiveAudioDown.TYPE)) continue;
            // 追踪近似：对方的区块可见范围包含发送者所在区块（与实体追踪同一套视距）
            boolean tracking = o.getChunkTrackingView().contains(chunk);
            cands.add(new Candidate(o.getId(), key, new Pos(o.getX(), o.getY(), o.getZ()), tracking));
            candPlayers.add(o);
        }
        if (cands.isEmpty()) return List.of();
        List<Sender> active = activeSenders(from.getServer().getTickCount(), nowMs);
        Tracks tracks = (lid, sid) -> {
            var l = level.getEntity(lid);
            var s = level.getEntity(sid);
            return l instanceof ServerPlayer lp && s != null && lp.getChunkTrackingView().contains(s.chunkPosition());
        };
        List<Candidate> picked = select(new Pos(from.getX(), from.getY(), from.getZ()), key, from.getId(), cands,
                ServerConfig.LIVE_AUDIO_RANGE.get(), active, tracks, MAX_SENDERS_PER_LISTENER);
        List<ServerPlayer> out = new ArrayList<>(picked.size());
        for (Candidate c : picked) out.add(candPlayers.get(cands.indexOf(c)));
        return out;
    }

    /** 服务端：玩家登录时告诉 0.1.1 客户端实时音频开没开（0.1.0 客户端没有这个频道，不发）。 */
    public static void sendConfig(ServerPlayer p) {
        var net = Platform.get().network();
        if (!net.canSend(p, LiveAudioPayload.LiveAudioConfig.TYPE)) return;
        net.sendToPlayer(p, new LiveAudioPayload.LiveAudioConfig(ServerConfig.LIVE_AUDIO_ENABLED.get(), ServerConfig.LIVE_AUDIO_RANGE.get()));
    }

    /** 客户端处理函数：记下服务器的实时音频设置。 */
    public static void onClientConfig(LiveAudioPayload.LiveAudioConfig c) {
        dev.riffcraft.jam.client.ServerLiveAudio.update(c.enabled(), c.range());
    }

    /** 客户端处理函数：先登记发送者（K 菜单的"正在听到"列表），再转交给当前的 {@link LiveAudioSink}。 */
    public static void onClientPacket(LiveAudioPayload.LiveAudioDown p) {
        dev.riffcraft.jam.client.HeardPlayersFeed.note(p);
        LiveAudioSink.current().accept(p);
    }
}
