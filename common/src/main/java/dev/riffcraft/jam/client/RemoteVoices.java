package dev.riffcraft.jam.client;

import dev.riffcraft.jam.codec.OpusCodec;
import dev.riffcraft.jam.net.JitterBuffer;
import dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioDown;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * 附近玩家的实时音频（接收端）。三个线程各管一段：
 * <pre>
 * 主线程   offer()：实体 id → 玩家 UUID（不是玩家就丢）→ 静音名单（缓存的 Set）→ SPSC 队列
 *          updatePositions()（每 tick）：写每路的位置（volatile Vec3），选最近的 8 路设为可听
 * 解码线程 decodeTick()（RiffCraft-JamDecode，约 5 ms 一轮）：取队列 → 每路的 JitterBuffer.push；
 *          每 20 ms 每路 pull 一次 → Opus 解码/丢包补偿 → 该路的 PcmRing；1 s 没包就释放
 * 输出线程 Voice.read()（经 {@link RemoteMix.Bus#mix}）：只读 PcmRing，零分配、无锁
 * </pre>
 * 每路的 JitterBuffer 和 Decoder 只在解码线程里碰（它们单线程、Concentus 每次调用会分配内存）。
 * streamEpoch 变了（对方重新开始弹）或同一实体 id 换了玩家：旧的一路整个释放，新建一路（缓冲、解码器全新）。
 */
public final class RemoteVoices {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    public static final int MAX_MIXED = 8;
    /** 同时跟踪（解码）的上限；更多的发送者的包直接丢。 */
    public static final int MAX_TRACKED = 32;
    public static final long RELEASE_NANOS = 1_000_000_000L;
    public static final int JITTER_TARGET_MS = 60;
    private static final long FRAME_NANOS = JitterBuffer.FRAME_MS * 1_000_000L;
    private static final int FRAME = OpusCodec.FRAME;
    /** 输出端开始读之前先攒 2 帧（40 ms）；超过 6 帧就丢到 3 帧，防止时钟漂移让延迟越积越多。 */
    private static final int PRIME = 2 * FRAME, HIGH_WATER = 6 * FRAME, LOW_WATER = 3 * FRAME;

    /** 实体 id → 玩家 UUID；不是玩家（或不在当前世界）返回 null。主线程调用。 */
    @FunctionalInterface
    public interface Resolver {
        UUID playerUuid(int entityId);
    }

    private record Inbound(int gen, int entityId, UUID uuid, int seq, int epoch, byte[][] frames, long arrival) {}

    private final Resolver resolver;
    private final Supplier<Set<UUID>> muted;
    private final RemoteMix.Bus bus;
    private final SpscQueue<Inbound> inbound = new SpscQueue<>(512);
    /** 主线程每 clearAll 加 1；解码线程看到变化就释放所有路并丢掉旧队列里的包。 */
    private volatile int generation;

    // ---- 解码线程独占
    private final Map<Integer, Voice> voices = new HashMap<>();
    private int seenGeneration;
    private int resets;
    /** 发布给主线程/测试的快照。 */
    private volatile Voice[] snapshot = new Voice[0];

    // ---- 计数（主线程写）
    private int droppedNonPlayer, droppedMuted, droppedQueueFull;

    public RemoteVoices(Resolver resolver, Supplier<Set<UUID>> muted, RemoteMix.Bus bus) {
        this.resolver = resolver;
        this.muted = muted;
        this.bus = bus;
    }

    // ---------------- 主线程

    /** 收到一个下行包。返回是否进了解码队列。 */
    public boolean offer(LiveAudioDown p, long nowNanos) {
        UUID id = resolver.playerUuid(p.senderEntityId());
        if (id == null) { droppedNonPlayer++; return false; }
        if (muted.get().contains(id)) { droppedMuted++; return false; }
        if (!inbound.offer(new Inbound(generation, p.senderEntityId(), id, p.seq(), p.streamEpoch(), p.frames(), nowNanos))) {
            droppedQueueFull++;
            return false;
        }
        return true;
    }

    /** 登出 / 换世界：释放所有路（实体 id 只在一个世界里有效）。 */
    public void clearAll() { generation++; }

    /** 每 tick：更新位置；静音的、位置未知的不可听；其余按距离取最近的 {@value #MAX_MIXED} 路。 */
    public void updatePositions(IntFunction<Vec3> lookup, Vec3 listener) {
        Voice[] vs = snapshot;
        if (vs.length == 0) return;
        Set<UUID> m = muted.get();
        List<Voice> candidates = new ArrayList<>(vs.length);
        for (Voice v : vs) {
            Vec3 pos = lookup.apply(v.entityId);
            v.position = pos;
            v.dist2 = pos == null || m.contains(v.uuid) ? Double.POSITIVE_INFINITY : pos.distanceToSqr(listener);
            if (v.dist2 != Double.POSITIVE_INFINITY) candidates.add(v);
        }
        candidates.sort(Comparator.comparingDouble(v -> v.dist2));
        for (Voice v : vs) v.audible = false;
        for (int i = 0; i < Math.min(MAX_MIXED, candidates.size()); i++) candidates.get(i).audible = true;
    }

    public int droppedNonPlayer() { return droppedNonPlayer; }
    public int droppedMuted() { return droppedMuted; }
    public int droppedQueueFull() { return droppedQueueFull; }

    /** 当前各路（快照）。 */
    public Voice[] voices() { return snapshot; }

    public Voice voice(int entityId) {
        for (Voice v : snapshot) if (v.entityId == entityId) return v;
        return null;
    }

    // ---------------- 解码线程

    /** epoch 变化导致的重置次数（解码线程写）。 */
    public int resets() { return resets; }

    public void decodeTick(long now) {
        boolean changed = false;
        int gen = generation;
        if (gen != seenGeneration) {
            seenGeneration = gen;
            changed |= releaseAll();
        }
        for (Inbound in; (in = inbound.poll()) != null; ) {
            if (in.gen != gen) continue;   // clearAll 之前的包
            Voice v = voices.get(in.entityId);
            if (v != null && (v.epoch != in.epoch || !v.uuid.equals(in.uuid))) {
                release(v);
                resets++;
                v = null;
                changed = true;
            }
            if (v == null) {
                if (voices.size() >= MAX_TRACKED) continue;
                try {
                    v = new Voice(in.entityId, in.uuid, in.epoch, in.arrival);
                } catch (Throwable t) {
                    LOG.warn("Could not create live audio decoder", t);
                    continue;
                }
                voices.put(in.entityId, v);
                bus.add(v);
                changed = true;
            }
            for (int i = 0; i < in.frames.length; i++) v.jb.push((in.seq + i) & 0xFFFF, in.frames[i], in.arrival);
            v.lastPacket = in.arrival;
        }
        if (!voices.isEmpty()) {
            List<Voice> expired = null;
            for (Voice v : voices.values()) {
                v.pullUntil(now);
                if (now - v.lastPacket > RELEASE_NANOS) {
                    if (expired == null) expired = new ArrayList<>();
                    expired.add(v);
                }
            }
            if (expired != null) {
                for (Voice v : expired) release(v);
                changed = true;
            }
        }
        if (changed) snapshot = voices.values().toArray(new Voice[0]);
    }

    private void release(Voice v) {
        voices.remove(v.entityId);
        bus.remove(v);
    }

    private boolean releaseAll() {
        if (voices.isEmpty()) return false;
        for (Voice v : voices.values()) bus.remove(v);
        voices.clear();
        return true;
    }

    // ---------------- 解码线程的生命周期

    private volatile Thread thread;

    public synchronized void start() {
        if (thread != null) return;
        Thread t = new Thread(this::loop, "RiffCraft-JamDecode");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    public synchronized void stop() {
        Thread t = thread;
        thread = null;
        if (t != null) {
            LockSupport.unpark(t);
            try { t.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        clearAll();
        if (t == null || !t.isAlive()) {   // 线程已退出：在这里收尾
            seenGeneration = generation;
            releaseAll();
            while (inbound.poll() != null) { /* 丢掉 */ }
            snapshot = new Voice[0];
        }
    }

    private void loop() {
        Thread me = Thread.currentThread();
        while (thread == me) {
            try {
                decodeTick(System.nanoTime());
            } catch (Throwable t) {
                LOG.error("Live audio decode tick failed", t);
            }
            LockSupport.parkNanos(5_000_000L);
        }
    }

    // ---------------- 一路

    /** 一个远程玩家的一个演奏流。 */
    public static final class Voice implements RemoteMix.MixSource {
        final int entityId;
        final UUID uuid;
        final int epoch;
        // 解码线程独占
        final JitterBuffer jb = new JitterBuffer(JITTER_TARGET_MS);
        final OpusCodec.Decoder dec = OpusCodec.decoder();
        private final float[] pcm = new float[FRAME];
        long lastPacket, nextPull;
        // 主线程写、输出线程读
        volatile Vec3 position;
        volatile boolean audible;
        double dist2;   // 仅主线程
        // 解码线程写、输出线程读
        final PcmRing ring = new PcmRing(8192);
        // 仅输出线程
        private boolean primed;

        Voice(int entityId, UUID uuid, int epoch, long now) {
            this.entityId = entityId;
            this.uuid = uuid;
            this.epoch = epoch;
            this.lastPacket = now;
            this.nextPull = now;
        }

        public int entityId() { return entityId; }
        public UUID uuid() { return uuid; }
        public int epoch() { return epoch; }
        public boolean audible() { return audible; }
        public int buffered() { return ring.available(); }

        /** 解码线程：按 20 ms 节拍把到期的帧拉出来解码进环；落后太多（线程被卡）就从现在重新计时。 */
        void pullUntil(long now) {
            if (now - nextPull > 10 * FRAME_NANOS) nextPull = now - FRAME_NANOS;
            while (now >= nextPull) {
                nextPull += FRAME_NANOS;
                JitterBuffer.Pull p = jb.pull(now);
                int n = switch (p.kind()) {
                    case FRAME -> dec.decode(p.data(), p.length(), pcm);
                    case CONCEAL -> dec.conceal(pcm);
                    case SILENCE -> 0;
                };
                if (n > 0 && ring.free() >= n) ring.write(pcm, 0, Math.min(n, FRAME));
            }
        }

        @Override
        public boolean read(float[] block, int frames) {
            if (!audible) {
                ring.skip(frames);   // 听不到也按时消耗，重新可听时不会放出一段旧声音
                primed = false;
                return false;
            }
            int avail = ring.available();
            if (!primed) {
                if (avail < PRIME) return false;
                primed = true;
            } else if (avail > HIGH_WATER) {
                ring.skip(avail - LOW_WATER);
            }
            int got = ring.read(block, 0, frames);
            if (got < frames) {
                Arrays.fill(block, got, frames, 0f);
                primed = false;   // 欠载：重新攒够再放
            }
            return got > 0;
        }

        @Override
        public Vec3 position() { return position; }
    }
}
