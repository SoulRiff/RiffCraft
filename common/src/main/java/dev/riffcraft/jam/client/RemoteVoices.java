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
 *          只有可听的路（最多 8 路）每 20 ms pull 一次 → Opus 解码/丢包补偿 → 该路的 PcmRing；
 *          不可听的路照收包（push）但不解码、不持有解码器，变成可听时先清空抖动缓冲再起播；1 s 没包就释放
 * 输出线程 Voice.read()（经 {@link RemoteMix.Bus#mix}）：只读 PcmRing，零分配、无锁
 * </pre>
 * 每路的 JitterBuffer 和 Decoder 只在解码线程里碰（它们单线程、Concentus 每次调用会分配内存——所以只给可听的路解码）。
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
    /**
     * 输出端的缓冲水位（样本数）：先攒 PRIME（40 ms）再放；平时保持在 [LOW_WATER, HIGH_WATER]，
     * 越界时每块只多丢/多补 1 个样本（插值，听不出来；最多纠正约 0.2% 的时钟偏差）；
     * 超过 HARD_WATER（漂移纠正跟不上，比如线程被卡后一下涌进来）才淡出 → 跳到 TRIM_TARGET → 淡入。
     */
    static final int PRIME = 2 * FRAME, LOW_WATER = FRAME, HIGH_WATER = 4 * FRAME,
            HARD_WATER = 6 * FRAME, TRIM_TARGET = 2 * FRAME + FRAME / 2;
    /** 淡入/淡出长度：4 ms。 */
    static final int FADE = 192;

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
        for (Voice v : vs) v.pick = false;
        for (int i = 0; i < Math.min(MAX_MIXED, candidates.size()); i++) candidates.get(i).pick = true;
        for (Voice v : vs) v.audible = v.pick;   // 一次写定：解码线程不会看到"先全关再打开"的中间态
    }

    public int droppedNonPlayer() { return droppedNonPlayer; }
    public int droppedMuted() { return droppedMuted; }
    public int droppedQueueFull() { return droppedQueueFull; }

    /** 当前各路（快照）。 */
    public Voice[] voices() { return snapshot; }

    /** 正在解码（持有解码器）的路数（解码线程的视角；测试/诊断用）。 */
    public int decodingCount() {
        int n = 0;
        for (Voice v : snapshot) if (v.decoding()) n++;
        return n;
    }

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
                v = new Voice(in.entityId, in.uuid, in.epoch, in.arrival);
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
        /** 只在可听时持有（懒创建，变不可听时丢掉）。 */
        private OpusCodec.Decoder dec;
        private boolean decoderFailed;
        int jbResets;
        private final float[] pcm = new float[FRAME];
        long lastPacket, nextPull;
        // 主线程写、输出线程读
        volatile Vec3 position;
        volatile boolean audible;
        double dist2;   // 仅主线程
        boolean pick;   // 仅主线程
        // 解码线程写、输出线程读
        final PcmRing ring = new PcmRing(8192);
        // 仅输出线程
        private boolean primed, wasAudible;
        private int fadeIn;            // 还剩多少个样本的淡入
        private int tailLeft;          // 欠载后"保持并衰减"的尾巴还剩多少样本
        private float tailHold, lastOut;
        private final float[] tmp = new float[4097];
        /**
         * 计数（输出线程写，测试/诊断读）。都是<b>样本级</b>的环水位纠正，和网络包无关（重复的包在抖动缓冲里去重，记 jbDup）：
         * squeezes = 读的那一刻环里超过 HIGH_WATER，多读 1 个样本（两个合一）；stretches = 不到 LOW_WATER，少读 1 个样本（插 1 个插值样本）；
         * 每次各改 1 个样本（1/48 ms）。两种来源，都正常：
         * <ul>
         *   <li>起播相位：锯齿谷底低于 LOW_WATER 时，stretches 一次性涨到"谷底差多少样本"（≤ 一帧）；</li>
         *   <li><b>持续的时钟漂移</b>：发送端按自己的时钟出帧，本机按声卡（DAC 晶振）的时钟取样本，两者差几十 ppm 很常见。
         *   本机声卡偏快 → stretches 匀速增长；偏慢 → squeezes 匀速增长。速率 ≈ 漂移 × 48000/s，例如 10 ppm ≈ 0.5 次/秒
         *   （回环测试里发送端由 System.nanoTime 定时、接收端由声卡定时，看到的就是这个）。这是这两个计数器存在的目的，不是 bug。</li>
         * </ul>
         * 要警惕的是远超时钟漂移的速率（每秒几十次 = 解码跟不上，或 ring 长期贴着水位线）。
         */
        int squeezes, stretches, trims, underruns;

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

        /** 解码线程：这一路是否在解码（持有解码器）。 */
        public boolean decoding() { return dec != null; }

        /**
         * 解码线程：按 20 ms 节拍把到期的帧拉出来解码进环；落后太多（线程被卡）就从现在重新计时。
         * 不可听：不拉、不解码、放掉解码器（包照样 push 进抖动缓冲）；刚变可听：新建解码器，积压超过正常深度就清空抖动缓冲（不放旧包）。
         */
        void pullUntil(long now) {
            if (!audible) {
                dec = null;
                nextPull = now;
                return;
            }
            if (dec == null) {
                if (decoderFailed) return;
                try {
                    dec = OpusCodec.decoder();
                } catch (Throwable t) {
                    decoderFailed = true;
                    LOG.warn("Could not create live audio decoder", t);
                    return;
                }
                // 不可听期间积压的包比正常缓冲还多：清空，从下一个包重新起播（新出现的一路攒的那一两帧照常播）
                if (jb.depthMs() > JITTER_TARGET_MS) {
                    jb.reset();
                    jbResets++;
                }
                nextPull = now;
            }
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
            if (dev.riffcraft.platform.DevHooks.ACTIVE) jbDepthPub = jb.depthMs();
        }

        /** 测试钩子用：解码线程最近一次发布的抖动缓冲深度（ms）；只在 -Driffcraft.test.* 时更新，否则恒为 0。 */
        private volatile int jbDepthPub;

        public int jitterDepthMs() { return jbDepthPub; }

        /** 诊断计数（跨线程读，近似值）。 */
        public String diagnostics() {
            return "entity=" + entityId + " underruns=" + underruns + " ringSqueeze=" + squeezes + " ringStretch=" + stretches + " trims=" + trims
                    + " jbResets=" + jbResets + " jbDropped=" + jb.droppedFrames + " jbLate=" + jb.lateFrames + " jbDup=" + jb.duplicateFrames
                    + " ringOverflow=" + ring.overflow();
        }

        /**
         * 输出线程：零分配、无锁。不可听时清空环（重新可听时不会放旧声音），从可听变不可听的那一块淡出。
         * 欠载时把最后一个样本保持并在 {@value #FADE} 个样本内线性衰减到 0（不会在波形中间直接归零）。
         */
        @Override
        public boolean read(float[] block, int frames) {
            if (!audible) {
                boolean out = false;
                if (wasAudible && primed) {   // 刚变成不可听：这一块淡出
                    int got = ring.read(block, 0, frames);
                    int n = Math.min(FADE, got);
                    for (int i = 0; i < n; i++) block[i] *= 1f - (i + 1f) / n;
                    Arrays.fill(block, n, frames, 0f);
                    out = got > 0;
                }
                ring.clear();
                wasAudible = primed = false;
                fadeIn = tailLeft = 0;
                lastOut = 0f;
                return out;
            }
            wasAudible = true;
            int avail = ring.available();
            if (!primed) {
                if (avail < PRIME) {
                    if (tailLeft > 0) { decay(block, 0, frames); return true; }
                    return false;
                }
                primed = true;
                fadeIn = FADE;
                tailLeft = 0;
            }
            if (avail > HARD_WATER) {
                trim(block, frames);
                lastOut = block[frames - 1];
                return true;
            } else if (avail < frames) {
                int got = ring.read(block, 0, avail);
                applyFadeIn(block, 0, got);
                tailHold = got > 0 ? block[got - 1] : lastOut;
                tailLeft = FADE;
                decay(block, got, frames);
                primed = false;
                underruns++;
                lastOut = 0f;
                return true;
            } else if (avail > HIGH_WATER && frames >= 2 && frames + 1 <= tmp.length) {
                // 多读 1 个样本，在块中间把相邻两个合成一个
                ring.read(tmp, 0, frames + 1);
                int k = frames / 2;
                System.arraycopy(tmp, 0, block, 0, k);
                block[k] = 0.5f * (tmp[k] + tmp[k + 1]);
                System.arraycopy(tmp, k + 2, block, k + 1, frames - k - 1);
                squeezes++;
            } else if (avail < LOW_WATER && frames >= 2) {
                // 少读 1 个样本，在块中间插一个插值样本
                ring.read(tmp, 0, frames - 1);
                int k = frames / 2;
                System.arraycopy(tmp, 0, block, 0, k);
                block[k] = 0.5f * (tmp[k - 1] + tmp[k]);
                System.arraycopy(tmp, k, block, k + 1, frames - 1 - k);
                stretches++;
            } else {
                ring.read(block, 0, frames);
            }
            applyFadeIn(block, 0, frames);
            lastOut = block[frames - 1];
            return true;
        }

        /** 最后手段：前 FADE 个样本淡出到 0，跳到 TRIM_TARGET，再从 0 淡入。 */
        private void trim(float[] block, int frames) {
            int n1 = Math.min(FADE, frames);
            ring.read(block, 0, n1);
            applyFadeIn(block, 0, n1);
            for (int i = 0; i < n1; i++) block[i] *= 1f - (i + 1f) / n1;
            ring.skip(ring.available() - TRIM_TARGET);
            int rest = frames - n1;
            int got = ring.read(block, n1, rest);
            if (got < rest) Arrays.fill(block, n1 + got, frames, 0f);
            fadeIn = FADE;
            applyFadeIn(block, n1, frames);   // 剩下的淡入（块太小时下一块接着淡）
            trims++;
        }

        private void applyFadeIn(float[] block, int from, int to) {
            for (int i = from; i < to && fadeIn > 0; i++, fadeIn--) block[i] *= (float) (FADE - fadeIn) / FADE;
        }

        private void decay(float[] block, int from, int frames) {
            for (int i = from; i < frames; i++) {
                if (tailLeft > 0) block[i] = tailHold * (--tailLeft) / FADE;
                else block[i] = 0f;
            }
        }

        @Override
        public Vec3 position() { return position; }
    }
}
