package dev.riffcraft.test;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.client.RemoteVoices;
import dev.riffcraft.jam.net.LiveAudioSink;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 多人实时音频端到端延迟测试的客户端钩子。只有 {@link TestConfig#ACTIVE} 时才会被加载（各调用点都先判断它）。
 * <ul>
 * <li>发送端：引擎换成 {@link SyntheticClickBackend}（不用任何输入设备）；手里有拨片+副手吉他后自动开始演奏；
 *     确保"让附近玩家听到我"开着；每个咔哒进信号链时记 {@code [rc-test] tx n=<seq> t=<epochMicros>}。</li>
 * <li>接收端：在 RemoteMixOutput 把混好的块交给 OpenAL 之前做起音检测，记
 *     {@code [rc-test] rx from=<player> t=<epochMicros> jb=<ms> ring=<ms> out=<ms>}。</li>
 * </ul>
 * 音频线程只往 {@link EventRing} 写原始类型；格式化和日志 I/O 在 RiffCraft-TestLog 线程里做。
 */
public final class TestHooks {
    private TestHooks() {}

    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    public static final TestConfig CFG = TestConfig.CURRENT;
    /** 发送端：(seq, epochMicros, clickIndex)。 */
    private static final EventRing TX = new EventRing(4096, 3);
    /** 接收端：(epochMicros, uuidMost, uuidLeast, jbMs, ringSamples, outMicros)。 */
    private static final EventRing RX = new EventRing(4096, 6);
    private static final OnsetDetector ONSET = new OnsetDetector(48000f, 1, CFG.onsetThreshold(), 50, 300);
    private static volatile long txCount, rxCount;
    private static long joinNanos = Long.MIN_VALUE;
    private static boolean finished, waitingLogged, wasPlaying;
    private static int ticks;
    private static long lastRxCount, lastRxNanos;
    /** 输出线程写、主线程读（诊断用，近似）：最近一个诊断窗口里混音块的最大/最小峰值。 */
    private static volatile float winPeak, winFloor = Float.MAX_VALUE;
    private static ScheduledExecutorService delayer;

    static {
        Thread t = new Thread(TestHooks::logLoop, "RiffCraft-TestLog");
        t.setDaemon(true);
        t.start();
        LOG.info("[rc-test] hooks active: {} (clock = Instant.now() anchor + System.nanoTime(), epoch micros)", CFG);
    }

    // ---------------- 主线程

    /** 进世界（在 ClientAudio.prewarm 之前调）。 */
    public static void onLogin() {
        ClientConfig.MIC_CONSENT.set(true);   // 自动测试没人点"启用音频输入"
        if (CFG.sender()) ClientAudio.ENGINE.setBackendOverride(() -> new SyntheticClickBackend(CFG, TX));
        if (joinNanos == Long.MIN_VALUE) joinNanos = System.nanoTime();
        LOG.info("[rc-test] joined role={} t={}", CFG.role(), TestClock.epochMicros());
    }

    /** 每个客户端 tick（ClientHooks.onClientTick 末尾）。 */
    public static void onClientTick() {
        Minecraft mc = Minecraft.getInstance();
        if (finished || mc.player == null || mc.getConnection() == null) return;
        ticks++;
        if (CFG.sender() && !CFG.shotsSmoke()) senderTick(mc);   // 截图冒烟自己管演奏（ConsentSmoke）
        if (ModelShots.ENABLED) ModelShots.tick(mc);
        boolean deskDone = CFG.deskSmoke() && DeskSmoke.tick(mc);
        boolean shotsDone = CFG.shotsSmoke() && ScreenShots.tick(mc);
        logBackends(mc);
        if (CFG.receiver() && ticks % 200 == 0) {
            LOG.info("[rc-test] diag rx={} srcPeak={} srcFloor={} out=[{}] voices={}", rxCount, winPeak, winFloor, outputQueueDesc, voiceDiagnostics());
            winPeak = 0f;
            winFloor = Float.MAX_VALUE;
        }
        long now = System.nanoTime();
        long rx = rxCount;
        if (rx != lastRxCount) { lastRxCount = rx; lastRxNanos = now; }
        boolean timeUp = CFG.durationSec() > 0 && joinNanos != Long.MIN_VALUE && now - joinNanos >= CFG.durationSec() * 1_000_000_000L;
        boolean idle = CFG.idleQuitSec() > 0 && rx > 0 && now - lastRxNanos >= CFG.idleQuitSec() * 1_000_000_000L;
        if (timeUp || idle || deskDone || shotsDone) {
            finished = true;
            if (CFG.sender() && ClientAudio.isPlaying()) ClientAudio.stop();
            // 让日志线程把剩下的事件写完再汇总
            try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            LOG.info("[rc-test] summary role={} reason={} tx={} rx={} txDropped={} rxDropped={} voices={}",
                    CFG.role(), timeUp ? "duration" : idle ? "idle" : deskDone ? "desk" : "shots", txCount, rxCount, TX.dropped(), RX.dropped(), voiceDiagnostics());
            if (CFG.quit()) {
                LOG.info("[rc-test] quitting");
                mc.stop();
            }
        }
    }

    private static boolean engineLogged, outputLogged;

    /** 测试开始时打一次实际在用的后端/模式与延迟估计：{@code [rc-test] backend=...}。 */
    private static void logBackends(Minecraft mc) {
        if (CFG.sender() && !engineLogged && ClientAudio.isPlaying() && "OK".equals(ClientAudio.ENGINE.status())) {
            engineLogged = true;
            var lat = ClientAudio.ENGINE.latency();
            LOG.info("[rc-test] backend=engine:{} input='{}' (synthetic source replaces capture on every backend; configured backend='{}' device='{}' ignored) "
                            + "latencyMs total={} (in={} block={} outQueue={} device={}) masterVol={} recordsVol={}",
                    ClientAudio.ENGINE.backendName(), ClientAudio.ENGINE.actualInput(), ClientConfig.BACKEND.get(), ClientConfig.INPUT_DEVICE.get(),
                    fmt(lat.totalMs()), fmt(lat.inputMs()), fmt(lat.blockMs()), fmt(lat.outputQueueMs()), fmt(lat.deviceMs()),
                    mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER),
                    mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.RECORDS));
        }
        if (CFG.receiver() && !outputLogged && outputDevice != null && lastOutMicros >= 0) {
            outputLogged = true;
            LOG.info("[rc-test] backend=remote-output:{} device='{}' mode={} "
                            + "queue=[{}] estOutLatencyMs={} ({}) listenerGain={} (onset detection is before gain)",
                    outputBackend, outputDevice, outputMode, outputQueueDesc, fmt(lastOutMicros / 1000.0), outputEstimate,
                    RemoteMix.global().listener().gain());
        }
    }

    private static String fmt(double v) { return String.format(java.util.Locale.ROOT, "%.1f", v); }

    private static void senderTick(Minecraft mc) {
        if (!ClientConfig.SHARE_LIVE.get()) {   // 首次使用只是聊天栏提示（LiveShareNotice），没有要点的确认框；开关关着就打开
            ClientConfig.SHARE_LIVE.set(true);
            LOG.info("[rc-test] enabled shareLive");
        }
        boolean playing = ClientAudio.isPlaying();
        if (wasPlaying && !playing) {
            LOG.warn("[rc-test] sender stopped playing unexpectedly: engineRunning={} status='{}' screen={} paused={}",
                    ClientAudio.ENGINE.isRunning(), ClientAudio.ENGINE.status(),
                    mc.screen == null ? "none" : mc.screen.getClass().getName(), mc.isPaused());
        }
        wasPlaying = playing;
        if (playing || ticks % 20 != 0) return;
        var p = mc.player;
        boolean pick = p.getMainHandItem().getItem() instanceof dev.riffcraft.item.PickItem;
        boolean guitar = p.getOffhandItem().getItem() instanceof dev.riffcraft.item.GuitarItem
                && dev.riffcraft.item.GuitarItem.strung(p.getOffhandItem());
        if (!pick || !guitar) {
            if (!waitingLogged) {
                waitingLogged = true;
                LOG.info("[rc-test] sender waiting for pick in main hand + strung guitar in off hand (pick={} guitar={})", pick, guitar);
            }
            return;
        }
        if (mc.screen != null) mc.setScreen(null);
        ClientAudio.toggle();
        LOG.info("[rc-test] sender toggle play -> playing={}", ClientAudio.isPlaying());
    }

    /** 接收端可选：给下行包加人为延迟/抖动（在调度线程里等，再交回主线程）。 */
    public static LiveAudioSink wrapSink(LiveAudioSink sink) {
        if (!CFG.receiver() || (CFG.netDelayMs() <= 0 && CFG.netJitterMs() <= 0)) return sink;
        synchronized (TestHooks.class) {
            if (delayer == null) {
                delayer = Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "RiffCraft-TestNetDelay");
                    t.setDaemon(true);
                    return t;
                });
            }
        }
        LOG.info("[rc-test] simulated network delay {} ms + jitter 0..{} ms", CFG.netDelayMs(), CFG.netJitterMs());
        return p -> {
            long d = CFG.netDelayMs() * 1000L + (CFG.netJitterMs() > 0 ? ThreadLocalRandom.current().nextLong(CFG.netJitterMs() * 1000L + 1) : 0);
            delayer.schedule(() -> Minecraft.getInstance().execute(() -> sink.accept(p)), d, TimeUnit.MICROSECONDS);
        };
    }

    // ---------------- 输出线程（RiffCraft-JamOut）

    /** 正在检测的那一路（第一路远程玩家声源）；只在输出线程里读写。 */
    private static RemoteMix.MixSource tracked;
    /** 这一块第一个样本到出声的估计（微秒）；beginMixBlock 写，onSource 用。 */
    private static long blockOutMicros;
    private static final float[] ZERO = new float[4096];
    /** 最近一次的输出延迟估计（微秒），主线程打 backend 行用。 */
    private static volatile long lastOutMicros = -1;
    private static volatile String outputDevice;

    /** RemoteMixOutput 打开了输出设备（输出线程，非实时路径）。 */
    public static void outputOpened(String device) { outputDevice = device == null || device.isEmpty() ? "default" : device; }

    /** 远程混音输出队列的当前状态（打开、学到更长周期、断流时由输出线程调；不在每块的路径上）。 */
    public static void outputQueue(String desc) { outputQueueDesc = desc; }

    private static volatile String outputQueueDesc = "?";

    /**
     * 远程混音输出用的是哪种设备（OpenAL Soft / WASAPI 共享），打开时由输出线程调。
     * @param label    backend 行里 remote-output: 后面的名字（"OpenAL-Soft" / "WASAPI-shared"）
     * @param mode     模式说明
     * @param estimate estOutLatencyMs 是怎么估的
     */
    public static void outputBackend(String label, String mode, String estimate) {
        outputBackend = label;
        outputMode = mode;
        outputEstimate = estimate;
    }

    private static volatile String outputBackend = "OpenAL-Soft",
            outputMode = "shared(OpenAL Soft default backend; WASAPI shared on Windows, CoreAudio on macOS)",
            outputEstimate = "queue ahead + AL_SOFT_source_latency";

    /**
     * RemoteMixOutput 每混一块之前调：记下这一块的输出延迟估计；正在检测的那一路不在总线上了就换一路。
     * @param outMicros 这一块第一个样本到出声的估计（排在它前面的 OpenAL 队列 + 设备延迟）
     */
    public static void beginMixBlock(RemoteMix.Bus bus, long outMicros) {
        blockOutMicros = outMicros;
        lastOutMicros = outMicros;
        RemoteMix.MixSource t = tracked;
        if (t == null) return;
        for (RemoteMix.MixSource s : bus.sources()) if (s == t) return;
        tracked = null;
    }

    /**
     * {@link RemoteMix.SourceTap}：每路解码后的原始单声道 PCM，在距离衰减、听者增益（主音量 / 唱片机音量 / 其他玩家音量）之前，
     * 增益为 0 时也会调到——起音检测与音量设置无关。只做起音检测 + 原始类型写入。
     */
    public static void onSource(RemoteMix.MixSource s, float[] block, int frames, boolean has) {
        if (!CFG.receiver() || !(s instanceof RemoteVoices.Voice v)) return;
        if (tracked == null) tracked = s;
        if (s != tracked) return;
        float[] src = has ? block : ZERO;
        int n = Math.min(frames, has ? block.length : ZERO.length);
        if (has) {
            float pk = 0f;
            for (int i = 0; i < n; i++) { float a = Math.abs(block[i]); if (a > pk) pk = a; }
            if (pk > winPeak) winPeak = pk;
            if (pk < winFloor) winFloor = pk;
        }
        int k = ONSET.process(src, n);
        if (k < 0) return;
        long t = TestClock.epochMicros() + k * 1_000_000L / 48_000L;
        UUID u = v.uuid();
        RX.put(t, u.getMostSignificantBits(), u.getLeastSignificantBits(), v.jitterDepthMs(), v.buffered(), blockOutMicros);
    }

    // ---------------- 日志线程

    private static void logLoop() {
        long[] e = new long[6];
        while (true) {
            boolean any = false;
            while (TX.poll(e)) {
                any = true;
                txCount++;
                LOG.info("[rc-test] tx n={} t={} click={}", e[0], e[1], e[2]);
            }
            while (RX.poll(e)) {
                any = true;
                rxCount++;
                LOG.info("[rc-test] rx from={} t={} jb={} ring={} out={}", name(e[1], e[2]), e[0], e[3],
                        e[4] < 0 ? "-1" : String.format(java.util.Locale.ROOT, "%.2f", e[4] / 48.0),
                        String.format(java.util.Locale.ROOT, "%.2f", e[5] / 1000.0));
            }
            if (!any) {
                try { Thread.sleep(20); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private static String name(long most, long least) {
        if (most == 0 && least == 0) return "?";
        UUID u = new UUID(most, least);
        try {
            var c = Minecraft.getInstance().getConnection();
            var info = c == null ? null : c.getPlayerInfo(u);
            if (info != null) return info.getProfile().getName();
        } catch (Throwable ignored) {
            // 名字只是方便看
        }
        return u.toString();
    }

    private static String voiceDiagnostics() {
        StringBuilder sb = new StringBuilder("[");
        for (RemoteMix.MixSource s : RemoteMix.global().sources()) {
            if (s instanceof RemoteVoices.Voice v) sb.append(v.diagnostics()).append(' ');
        }
        return sb.append(']').toString();
    }
}
