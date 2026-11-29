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

    /** 在同维度、正在追踪发送者、距离 ≤ range（三维，含边界）的候选里，排除发送者自己。 */
    public static List<Candidate> select(Pos senderPos, String senderLevelKey, int senderId, List<Candidate> candidates, double range) {
        double r2 = range * range;
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : candidates) {
            if (c.id() == senderId || !c.tracking() || !c.levelKey().equals(senderLevelKey)) continue;
            if (c.pos().distSqr(senderPos) <= r2) out.add(c);
        }
        return out;
    }

    /** 每个玩家一份：1 秒滑动窗口字节预算 + 丢包计数/日志节流。 */
    public static final class State {
        private static final int BUCKETS = 20;                 // 窗口 1000 ms，每格 50 ms
        private static final long BUCKET_MS = 50;
        private final long[] bucketStart = new long[BUCKETS];
        private final int[] bucketBytes = new int[BUCKETS];
        private int dropped;
        private int droppedAtLastLog;
        private long lastLogMs = Long.MIN_VALUE;

        /** @return null = 放行（并记入预算）；否则是丢弃原因（已计数）。 */
        public synchronized Drop admit(long nowMs, int bytes, boolean enabled, boolean playing, boolean spectatorOrDead, int maxBytesPerSecond) {
            Drop d = !enabled ? Drop.DISABLED
                    : !playing ? Drop.NOT_PLAYING
                    : spectatorOrDead ? Drop.SPECTATOR_OR_DEAD
                    : null;
            if (d == null) {
                int used = 0;
                for (int i = 0; i < BUCKETS; i++) {
                    if (nowMs - bucketStart[i] < BUCKETS * BUCKET_MS && nowMs >= bucketStart[i]) used += bucketBytes[i];
                }
                if (used + bytes > maxBytesPerSecond) {
                    d = Drop.RATE_LIMITED;
                } else {
                    long slotStart = nowMs - Math.floorMod(nowMs, BUCKET_MS);
                    int i = (int) Math.floorMod(slotStart / BUCKET_MS, (long) BUCKETS);
                    if (bucketStart[i] != slotStart) { bucketStart[i] = slotStart; bucketBytes[i] = 0; }
                    bucketBytes[i] += bytes;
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

    public static State state(UUID id) { return STATES.computeIfAbsent(id, k -> new State()); }

    /** 玩家下线时清掉限速状态。 */
    public static void forget(UUID id) { STATES.remove(id); }

    /** 服务端处理函数（主线程）。 */
    public static void onPacket(LiveAudioPayload.LiveAudioUp p, ServerPlayer from) {
        long now = System.currentTimeMillis();
        int bytes = 0;
        for (byte[] f : p.frames()) bytes += f.length;
        int[] st = StringWear.state(from.getUUID());
        State s = state(from.getUUID());
        Drop d = s.admit(now, bytes, ServerConfig.LIVE_AUDIO_ENABLED.get(), st != null && st[0] == 1,
                from.isSpectator() || !from.isAlive(), ServerConfig.LIVE_AUDIO_MAX_BPS.get());
        if (d != null) {
            if (s.shouldLog(now)) {
                RiffCraft.LOG.debug("Dropped live audio from {} ({}); {} dropped since last report", from.getGameProfile().getName(), d, s.takeDroppedSinceLog());
            }
            return;
        }
        recipients(from).forEach(r -> Platform.get().network().sendToPlayer(r,
                new LiveAudioPayload.LiveAudioDown(from.getId(), p.seq(), p.streamEpoch(), p.frames())));
    }

    private static List<ServerPlayer> recipients(ServerPlayer from) {
        var level = from.serverLevel();
        String key = level.dimension().location().toString();
        var chunk = from.chunkPosition();
        List<ServerPlayer> players = new ArrayList<>(level.players());
        List<Candidate> cands = new ArrayList<>(players.size());
        for (ServerPlayer o : players) {
            // 追踪近似：对方的区块可见范围包含发送者所在区块（与实体追踪同一套视距）
            boolean tracking = o.getChunkTrackingView().contains(chunk);
            cands.add(new Candidate(o.getId(), key, new Pos(o.getX(), o.getY(), o.getZ()), tracking));
        }
        List<Candidate> picked = select(new Pos(from.getX(), from.getY(), from.getZ()), key, from.getId(), cands, ServerConfig.LIVE_AUDIO_RANGE.get());
        List<ServerPlayer> out = new ArrayList<>(picked.size());
        for (Candidate c : picked) out.add(players.get(cands.indexOf(c)));
        return out;
    }

    /** 客户端处理函数：只转交给当前的 {@link LiveAudioSink}。 */
    public static void onClientPacket(LiveAudioPayload.LiveAudioDown p) {
        LiveAudioSink.current().accept(p);
    }
}
