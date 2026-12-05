package dev.riffcraft.audio;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import dev.riffcraft.audio.dsp.AmpSim;
import dev.riffcraft.audio.dsp.Effect;
import dev.riffcraft.audio.dsp.NoiseGate;
import dev.riffcraft.item.PedalType;

import dev.riffcraft.audio.io.AudioBackend;
import dev.riffcraft.audio.io.CaptureStallPolicy;
import dev.riffcraft.audio.io.InputPeakLog;
import dev.riffcraft.audio.io.JavaSoundBackend;
import dev.riffcraft.audio.io.LatencyEstimate;
import dev.riffcraft.audio.io.OpenAlBackend;
import dev.riffcraft.audio.io.PcmCodec;
import dev.riffcraft.audio.io.SilenceDetector;
import dev.riffcraft.audio.io.coreaudio.CoreAudioBackend;
import dev.riffcraft.audio.io.wasapi.CrashSentinel;
import dev.riffcraft.audio.io.wasapi.WasapiBackend;
import java.util.List;

/**
 * 实时音频引擎：声卡输入 → 噪声门 → 效果器链 → 箱头/箱体 → 立体声输出。
 * 在独立线程运行，和游戏主线程之间只通过 volatile 快照交换数据。
 */
public final class AudioEngine implements Runnable {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    /** 仅测试用：非空时用它创建后端（跳过 CoreAudio/OpenAL/Java Sound）。 */
    java.util.function.Supplier<AudioBackend> testBackendFactory;
    /** 仅测试用：非空时走 WASAPI 路径（不管是什么系统），用它创建 WASAPI 后端。 */
    java.util.function.Supplier<WasapiBackend> testWasapiFactory;
    /** WASAPI 崩溃哨兵（null = 第一次用 WASAPI 时按配置目录创建）；测试可以换成临时目录里的。 */
    CrashSentinel wasapiSentinel;
    public static final float DEFAULT_SAMPLE_RATE = 48000f;
    private static final int MAX_PEDALS = 16;

    private volatile ChainConfig config = ChainConfig.DRY;
    private volatile float inputPeak;
    private volatile String status = "";
    /** 当前拥有引擎的音频线程；null 表示已停止。只有拥有者线程会处理音频。 */
    private final java.util.concurrent.atomic.AtomicReference<Thread> owner = new java.util.concurrent.atomic.AtomicReference<>();
    private final Object lifecycle = new Object();
    /** 演奏模式的线程（预热/关闭线程不算"在运行"）。 */
    private volatile Thread playThread;

    private enum Mode { PLAY, WARM, CLOSE }
    private record Params(String input, String output, String backend, int channel, int blockFrames,
                          float inputGain, float outputVolume, double gateDb) {}

    // 暂存的后端（只在音频线程里访问；音频线程之间由 runAfter 串行）。
    // OpenAL Soft 打开/关闭设备时持有全局 ListLock，而 Minecraft 渲染线程每 tick 都会调用
    // alcGetInteger(ALC_CONNECTED) 检查自己的设备，也要拿这把锁 → 我们开设备的这段时间（Windows WASAPI 约 1 秒）画面冻结。
    // 所以设备打开一次后就留着：停止演奏只暂停，下次直接恢复；进世界时预热，退出世界时才关。
    // 采集卡住（恢复后 ALC_CAPTURE_SAMPLES 不再增长）时只重开采集设备（run() 里，CaptureStallPolicy 决定；
    // 后端不支持时整套重开）：播放设备、上下文、输出队列都留着，只拿两次 ListLock（关、开采集），这一次画面卡一下可以接受。
    // 卡过的那套设备记进 stallAfterResumeKeys：之后暂存时采集不停（只停播放），恢复时只丢掉攒下的旧数据，
    // 不再 alcCaptureStop/alcCaptureStart，也就不会每次开始演奏都卡住再重开（那样每次都要拿 ListLock，等于撤销了暂存）。
    private AudioBackend parked;
    private String parkedKey = "", parkedFallback = "";
    private volatile boolean devicesKept;
    /** 最近一次 acquireBackend 拿到的是不是从暂存恢复的（只在音频线程里访问）。 */
    private boolean lastAcquireResumed;
    /** 本次游戏里"从暂存恢复后采集卡住过"的设备组合（backendKey）；只在音频线程里访问（音频线程之间由 runAfter 串行）。 */
    private final java.util.Set<String> stallAfterResumeKeys = new java.util.HashSet<>();
    private final SilenceDetector silence = new SilenceDetector();

    // WASAPI（只在音频线程里访问，除了标注 volatile 的）。独占模式暂停时会释放声卡（WasapiBackend.pause），
    // 共享模式暂停只 Stop；都按 wasapiKey 暂存，设置没变就直接恢复。
    private WasapiBackend parkedWasapi;
    private String parkedWasapiKey = "";
    private boolean wasapiCrashChecked;
    /** 上次游戏在 WASAPI 里崩溃过（哨兵锁文件残留）：本次游戏不再用 WASAPI，界面提示一次（Task 4）。 */
    private volatile boolean wasapiDisabledByCrash;
    private volatile java.util.function.BooleanSupplier wasapiExclusive = () -> true;
    private volatile String wasapiSummary = "";
    /**
     * WASAPI 打不开的那套设置（backendKey+声道+独占开关）：本次游戏里不再重试，直接用 OpenAL，OpenAL 的预热/暂存照常
     * （否则每次开始演奏都要先关掉暂存的 OpenAL 再试 WASAPI，又回到"开设备卡画面"）。改设置或重启游戏会再试。
     */
    private String wasapiFailedKey = "", wasapiFailedReason = "";
    private CaptureStallPolicy wasapiStalls = new CaptureStallPolicy();

    private String deviceName = "", outputDeviceName = "", backendChoice = "auto";
    private volatile LatencyEstimate latency = LatencyEstimate.UNKNOWN;
    private volatile String backendName = "", warning = "";
    /** 实际在用的输入/输出设备名（设定的设备没连上时会自动改用默认设备）。 */
    private volatile String actualInput = "", actualOutput = "";
    private String fallbackReason = "";
    private int channel;
    private int blockFrames = 256;
    private float inputGain = 1f, outputVolume = 1f;
    private double gateDb = -62;
    private float sampleRate = DEFAULT_SAMPLE_RATE;

    // 只在音频线程里访问
    private ChainRunner runner;
    private NoiseGate gate;

    /** 输入设备列表。auto/openal 用 OpenAL 枚举，javasound 用 Java Sound 枚举。 */
    private static boolean useCoreAudio(String backend) {
        return "coreaudio".equals(backend) || ("auto".equals(backend) && CoreAudioLib_isMac());
    }

    private static boolean CoreAudioLib_isMac() {
        return System.getProperty("os.name", "").toLowerCase().contains("mac");
    }

    /** Windows 上 auto / wasapi 先走 WASAPI（失败退回 OpenAL → Java Sound）。 */
    private static boolean useWasapi(String backend) {
        return ("wasapi".equals(backend) || "auto".equals(backend)) && isWindows();
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    }

    /** K 菜单里可选的后端（按系统）。 */
    public static String[] backendChoices() {
        if (CoreAudioLib_isMac()) return new String[]{"auto", "coreaudio", "openal", "javasound"};
        if (isWindows()) return new String[]{"auto", "wasapi", "openal", "javasound"};
        return new String[]{"auto", "openal", "javasound"};
    }

    public static List<String> listInputDevices(String backend) {
        if (useWasapi(backend)) {
            try { return WasapiBackend.listInputDevices(); } catch (Throwable t) { LOG.warn("WASAPI device list failed", t); }
        }
        if (useCoreAudio(backend)) {
            try { return CoreAudioBackend.listInputDevices(); } catch (Throwable t) { LOG.warn("CoreAudio device list failed", t); }
        }
        if (!"javasound".equals(backend)) {
            try { return OpenAlBackend.listInputDevices(); } catch (Throwable t) { LOG.warn("OpenAL device list failed", t); }
        }
        return JavaSoundBackend.listInputDevices();
    }

    public static List<String> listOutputDevices(String backend) {
        if (useWasapi(backend)) {
            try { return WasapiBackend.listOutputDevices(); } catch (Throwable t) { LOG.warn("WASAPI device list failed", t); }
        }
        if (useCoreAudio(backend)) {
            try { return CoreAudioBackend.listOutputDevices(); } catch (Throwable t) { LOG.warn("CoreAudio device list failed", t); }
        }
        if (!"javasound".equals(backend)) {
            try { return OpenAlBackend.listOutputDevices(); } catch (Throwable t) { LOG.warn("OpenAL device list failed", t); }
        }
        return JavaSoundBackend.listOutputDevices();
    }

    /** 开始演奏（立刻返回；设备在音频线程里打开或从暂存里恢复）。 */
    public void start(String inputDevice, String outputDevice, String backend, int channel, int blockFrames,
                      double inputGain, double outputVolume, double gateDb) {
        launch(Mode.PLAY, params(inputDevice, outputDevice, backend, channel, blockFrames, inputGain, outputVolume, gateDb));
    }

    /** 预热：在后台线程里把设备打开并暂存（不出声、不算在运行），之后 start() 不用再开设备。CoreAudio 不需要预热。 */
    public void prewarm(String inputDevice, String outputDevice, String backend, int channel, int blockFrames,
                        double inputGain, double outputVolume, double gateDb) {
        launch(Mode.WARM, params(inputDevice, outputDevice, backend, channel, blockFrames, inputGain, outputVolume, gateDb));
    }

    /** 停止并在后台关闭暂存的设备（退出世界时调用）。 */
    public void shutdown() {
        launch(Mode.CLOSE, null);
    }

    /** 是否有暂存（已打开、已暂停）的设备可以直接恢复。 */
    public boolean devicesKept() { return devicesKept; }

    /** WASAPI 独占模式开关的来源（ClientConfig.audio.wasapiExclusive；Task 4 在 K 菜单里加开关）。 */
    public void setWasapiExclusive(java.util.function.BooleanSupplier source) {
        wasapiExclusive = source == null ? () -> true : source;
    }

    /** 上次游戏在 WASAPI 里崩溃，本次已自动改用 OpenAL（界面提示一次用）。 */
    public boolean wasapiCrashNotice() { return wasapiDisabledByCrash; }

    /** WASAPI 实际模式与回退原因，例如 "using shared-low (exclusive: capture: AUDCLNT_E_DEVICE_IN_USE)"；没用 WASAPI 时为 ""。 */
    public String wasapiSummary() { return wasapiSummary; }

    private static Params params(String in, String out, String backend, int channel, int blockFrames,
                                 double inputGain, double outputVolume, double gateDb) {
        return new Params(in == null ? "" : in, out == null ? "" : out, backend == null ? "auto" : backend,
                channel, blockFrames, (float) inputGain, (float) outputVolume, gateDb);
    }

    private void launch(Mode mode, Params p) {
        synchronized (lifecycle) {
            Thread prev = owner.getAndSet(null);   // 通知旧线程停止（不在这里等它）
            if (mode == Mode.PLAY) {
                status = "";
                actualInput = actualOutput = "";
            }
            Thread t = new Thread(() -> runAfter(prev, mode, p), "RiffCraft-Audio");
            t.setDaemon(true);
            t.setPriority(Thread.MAX_PRIORITY);
            playThread = mode == Mode.PLAY ? t : null;
            owner.set(t);
            t.start();
        }
    }

    /** 新线程先等旧线程完全结束（设备暂停/关闭、DSP 不再被使用），再接手，保证同一时刻只有一个线程碰后端。 */
    private void runAfter(Thread prev, Mode mode, Params p) {
        Thread me = Thread.currentThread();
        if (prev != null) {
            try { prev.join(5000); } catch (InterruptedException e) { owner.compareAndSet(me, null); return; }
            if (prev.isAlive()) {
                status = "gui.riffcraft.thread_stuck";
                LOG.error("Previous audio thread still alive after 5 s; not starting a new one");
                owner.compareAndSet(me, null);
                return;
            }
        }
        try {
            if (mode == Mode.CLOSE) { closeParked(); return; }
            deviceName = p.input();
            outputDeviceName = p.output();
            backendChoice = p.backend();
            channel = p.channel();
            blockFrames = p.blockFrames();
            inputGain = p.inputGain();
            outputVolume = p.outputVolume();
            gateDb = p.gateDb();
            if (mode == Mode.WARM) { warm(); return; }
        } finally {
            if (mode != Mode.PLAY) owner.compareAndSet(me, null);
        }
        run();
    }

    private String backendKey() {
        return backendChoice + "|" + deviceName + "|" + outputDeviceName + "|" + blockFrames;
    }

    /** 只有走 OpenAL 的选择才需要预热（CoreAudio 不碰 OpenAL 的锁；Java Sound 也不碰）。 */
    private boolean needsWarmBackend() {
        if (wasapiWanted()) return false;
        if (testBackendFactory != null) return true;
        return !"javasound".equals(backendChoice) && !useCoreAudio(backendChoice);
    }

    private void warm() {
        if (!needsWarmBackend()) {
            if (wasapiWanted()) {   // WASAPI 不碰 OpenAL 的锁，不用预热；设置没变的暂存流留着
                closeParkedOpenAl();
                if (!parkedWasapiKey.equals(wasapiKey())) closeParkedWasapi();
                return;
            }
            closeParked();
            return;
        }
        if (parked != null && parkedKey.equals(backendKey())) return;   // 已经是这套设备
        try {
            AudioBackend io = acquireBackend();
            park(io);
            LOG.info("Audio devices prewarmed: backend={} input='{}'", io.name(), deviceName.isEmpty() ? "default" : deviceName);
        } catch (Throwable t) {
            status = t.getClass().getSimpleName() + ": " + t.getMessage();
            LOG.warn("Audio prewarm failed (will retry when playing starts)", t);
        }
    }

    /** 暂停并暂存；不支持暂停的后端直接关闭。 */
    private void park(AudioBackend io) {
        io.keepCaptureWhilePaused(stallAfterResumeKeys.contains(backendKey()));
        if (io.pause()) {
            parked = io;
            parkedKey = backendKey();
            parkedFallback = fallbackReason;
            devicesKept = true;
        } else {
            io.close();
        }
    }

    private void closeParked() {
        AudioBackend b = parked;
        parked = null;
        devicesKept = false;
        if (b != null) b.close();
        closeParkedWasapi();
    }

    private void closeParkedOpenAl() {
        AudioBackend b = parked;
        parked = null;
        devicesKept = parkedWasapi != null;
        if (b != null) b.close();
    }

    private void closeParkedWasapi() {
        WasapiBackend w = parkedWasapi;
        parkedWasapi = null;
        parkedWasapiKey = "";
        devicesKept = parked != null;
        if (w != null) w.close();
    }

    /** 设置没变就恢复暂存的后端（不重新开设备，渲染线程不会被卡）；否则关掉暂存的，重新打开。 */
    private AudioBackend acquireBackend() throws Exception {
        lastAcquireResumed = false;
        if (parked != null) {
            AudioBackend b = parked;
            boolean same = parkedKey.equals(backendKey());
            parked = null;
            devicesKept = false;
            if (same) {
                try {
                    b.resume();
                    fallbackReason = parkedFallback;
                    lastAcquireResumed = true;
                    return b;
                } catch (Throwable t) {
                    LOG.warn("Kept audio devices could not resume; reopening", t);
                }
            }
            b.close();
        }
        return openBackend();
    }

    /** 通知音频线程停止；最多等 250 ms，不会长时间卡住调用者（游戏主线程）。 */
    public void stop() {
        Thread t;
        synchronized (lifecycle) { t = owner.getAndSet(null); }
        if (t != null && t != Thread.currentThread()) {
            try { t.join(250); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        inputPeak = 0;
    }

    private String combinedWarning(AudioBackend io) {
        if (status.startsWith("gui.riffcraft.input_stalled")) return status;   // 重试过还是卡：最明确的提示
        // 一直是数字静音：最可能是隐私设置/选错设备，这条提示最有用，优先显示
        if (inputGain > 0 && silence.silent(System.nanoTime())) return "gui.riffcraft.input_silent";
        String w = io.warning();
        if (fallbackReason.isEmpty()) return w;
        return w.isEmpty() ? fallbackReason : fallbackReason + "; " + w;
    }

    private boolean alive() {
        return owner.get() == Thread.currentThread();
    }

    public LatencyEstimate latency() { return latency; }
    public String backendName() { return backendName; }
    public String warning() { return warning; }
    public String actualInput() { return actualInput; }
    public String actualOutput() { return actualOutput; }

    public boolean isRunning() {
        Thread t = owner.get();
        return t != null && t == playThread;
    }
    public float inputPeak() { return inputPeak; }
    public String status() { return status; }
    public void setConfig(ChainConfig c) { config = c; }
    public void setGains(double in, double out) { inputGain = (float) in; outputVolume = (float) out; }

    /** 按选择打开后端：auto 先试 OpenAL，失败退回 Java Sound 并记下原因。 */
    private AudioBackend openBackend() throws Exception {
        if (testBackendFactory != null) {
            AudioBackend b = testBackendFactory.get();
            b.open(deviceName, outputDeviceName, blockFrames);
            return b;
        }
        if (!"javasound".equals(backendChoice)) {
            OpenAlBackend al = new OpenAlBackend();
            try {
                al.open(deviceName, outputDeviceName, blockFrames);
                return al;
            } catch (Throwable t) {
                al.close();
                if ("openal".equals(backendChoice)) throw t instanceof Exception e ? e : new RuntimeException(t);
                LOG.warn("OpenAL backend failed, falling back to Java Sound", t);
                JavaSoundBackend js = new JavaSoundBackend();
                js.open(deviceName, outputDeviceName, blockFrames);
                fallbackReason = "OpenAL: " + t.getMessage();
                return js;
            }
        }
        JavaSoundBackend js = new JavaSoundBackend();
        js.open(deviceName, outputDeviceName, blockFrames);
        return js;
    }

    private void resetDsp() {
        runner = new ChainRunner(sampleRate, dev.riffcraft.api.RiffCraftApi.chainStages());   // 附属模组的插入点在这时创建
        gate = new NoiseGate(sampleRate);
    }

    /** 在 CoreAudio 实时线程里处理一块：输入增益 → 电平 → 噪声门 → 效果链 → 箱头，给出左右增益。 */
    private void processRealtime(float[] buf, int n, float[] gains) {
        float ig = inputGain;
        for (int i = 0; i < n; i++) buf[i] *= ig;
        float pk = PcmCodec.peak(buf, n);
        silence.onBlock(pk, System.nanoTime());
        inputPeak = Math.max(pk, inputPeak * 0.85f);
        ChainConfig c = config;
        gate.setThresholdDb(gateDb);
        gate.process(buf, n);
        runner.process(c, buf, n);
        gains[0] = c.gainLeft() * outputVolume;
        gains[1] = c.gainRight() * outputVolume;
        ChainRunner.tap(buf, n, c.gainLeft(), c.gainRight(), outputVolume, sampleRate);
    }

    private enum CaResult { NOT_STARTED, ENDED, REOPEN }

    /** macOS 低延迟路径。NOT_STARTED：没能启动（auto 时继续尝试其他后端）；REOPEN：系统默认设备变了，需要重新打开。 */
    private CaResult runCoreAudio() throws Exception {
        CoreAudioBackend ca = new CoreAudioBackend();
        try {
            try {
                ca.open(deviceName, outputDeviceName, blockFrames, channel);
                sampleRate = (float) ca.sampleRate();
                resetDsp();
                ca.start(this::processRealtime);
            } catch (Throwable t) {
                if ("coreaudio".equals(backendChoice)) throw t instanceof Exception e ? e : new RuntimeException(t);
                LOG.warn("CoreAudio backend failed, trying OpenAL", t);
                fallbackReason = "CoreAudio: " + t.getMessage();
                return CaResult.NOT_STARTED;
            }
            backendName = "CoreAudio";
            actualInput = ca.inputName();
            actualOutput = ca.outputName();
            warning = ca.warning();
            status = "OK";
            int n = 0;
            while (alive()) {
                Thread.sleep(100);
                latency = ca.latency();
                warning = ig() > 0 && silence.silent(System.nanoTime()) ? "gui.riffcraft.input_silent" : ca.warning();
                if (n % 10 == 9 && LOG.isDebugEnabled()) {   // [diag] 诊断日志（调试级别，每秒一行）：用于排查"接箱头才有的反馈回声/爆音"
                    ChainConfig c = config;
                    LOG.debug("[diag] {} inPeak={} amp={} cabs={} gainL={} gainR={} pedals={} gateDb={} lat={}ms",
                            ca.diag(), String.format("%.3f", inputPeak), c.hasAmp(), c.cabinets(),
                            String.format("%.2f", c.gainLeft()), String.format("%.2f", c.gainRight()),
                            c.pedalTypes().length, gateDb, String.format("%.1f", latency.totalMs()));
                }
                if (++n % 5 == 0) {
                    if (ca.defaultDeviceChanged(deviceName, outputDeviceName)) {
                        LOG.info("System default audio device changed; reopening CoreAudio");
                        return CaResult.REOPEN;
                    }
                    if (!ca.healthy()) {
                        warning = ca.warning();
                        status = "gui.riffcraft.device_disconnected";
                        return CaResult.ENDED;
                    }
                }
            }
            return CaResult.ENDED;
        } finally {
            ca.close();
        }
    }

    private enum WaResult { NOT_STARTED, REOPEN, DONE }

    /** 这次 run 走不走 WASAPI（Windows 上 auto / wasapi；测试里 testWasapiFactory 非空）。 */
    private boolean wasapiPath() {
        return testWasapiFactory != null || (testBackendFactory == null && useWasapi(backendChoice));
    }

    /** 这次 run 要先试 WASAPI：是 WASAPI 路径、上次游戏没在 WASAPI 里崩溃、这套设置没失败过。 */
    private boolean wasapiWanted() {
        if (!wasapiPath()) return false;
        wasapiSentinel();   // 第一次：检查残留的锁文件
        return !wasapiDisabledByCrash && !wasapiKey().equals(wasapiFailedKey);
    }

    private String wasapiKey() {
        return backendKey() + "|" + channel + "|" + wasapiExclusive.getAsBoolean();
    }

    /** 第一次用到时创建哨兵并检查上次有没有崩溃（consumeLeftOver 一定在任何 beforeInit 之前）。 */
    private CrashSentinel wasapiSentinel() {
        if (wasapiSentinel == null) {
            java.nio.file.Path lock = null;
            try {
                lock = dev.riffcraft.platform.Platform.get().configDir().resolve("riffcraft-wasapi.lock");
            } catch (Throwable t) {
                LOG.warn("No config directory for the WASAPI crash sentinel; running without it", t);
            }
            wasapiSentinel = new CrashSentinel(lock, System::nanoTime);
        }
        if (!wasapiCrashChecked) {
            wasapiCrashChecked = true;
            CrashSentinel s = wasapiSentinel;
            if (s.consumeLeftOver()) {
                wasapiDisabledByCrash = true;
                LOG.warn("The previous session crashed while WASAPI was starting or running; using OpenAL for this session");
            }
            try {   // 正常退出游戏时（还在演奏、不到 5 秒）不要留下锁文件被误判为崩溃；原生崩溃不会跑这个钩子
                Runtime.getRuntime().addShutdownHook(new Thread(s::disarm, "RiffCraft-WASAPI-Sentinel"));
            } catch (Throwable ignored) {
                // JVM 正在退出
            }
        }
        return wasapiSentinel;
    }

    /**
     * Windows 低延迟路径（WASAPI）。NOT_STARTED：没能启动（继续 OpenAL → Java Sound）；REOPEN：卡住后重开一次；DONE：结束。
     * 打开/运行中的任何 Throwable（包括 JNA 的 UnsatisfiedLinkError 等）都不会传到游戏线程。
     */
    private WaResult runWasapi() throws Exception {
        CrashSentinel sentinel = wasapiSentinel();
        String key = wasapiKey();
        WasapiBackend wb = null;
        try {
            if (parkedWasapi != null) {
                WasapiBackend p = parkedWasapi;
                boolean same = parkedWasapiKey.equals(key);
                parkedWasapi = null;
                parkedWasapiKey = "";
                devicesKept = parked != null;
                if (same) {
                    try {
                        sentinel.beforeInit();
                        p.resume();
                        wb = p;
                    } catch (Throwable t) {
                        LOG.warn("Kept WASAPI stream could not resume; reopening: {}", t.toString());
                        sentinel.disarm();
                    }
                }
                if (wb == null) p.close();
            }
            if (wb == null) {
                wb = testWasapiFactory != null ? testWasapiFactory.get() : WasapiBackend.createNative();
                sentinel.beforeInit();
                wb.open(deviceName, outputDeviceName, blockFrames, channel, wasapiExclusive.getAsBoolean());
            }
            sampleRate = (float) wb.sampleRate();
            resetDsp();
            wb.start(this::processRealtime);
        } catch (Throwable t) {
            if (wb != null) {
                try { wb.close(); } catch (Throwable ignored) { /* 已经在失败路径上 */ }
            }
            sentinel.disarm();
            if (t instanceof WasapiBackend.WasapiException) LOG.warn("WASAPI backend failed, falling back to OpenAL: {}", t.getMessage());
            else LOG.warn("WASAPI backend failed, falling back to OpenAL", t);
            fallbackReason = "WASAPI: " + t.getMessage();
            wasapiSummary = "";
            wasapiFailedKey = key;
            wasapiFailedReason = fallbackReason;
            return WaResult.NOT_STARTED;
        }
        backendName = "WASAPI";
        actualInput = wb.inputName();
        actualOutput = wb.outputName();
        wasapiSummary = wb.chain() == null ? "" : wb.chain().summary();
        warning = wasapiWarning(wb);
        status = "OK";
        boolean clean = false;
        try {
            InputPeakLog peakLog = new InputPeakLog(System.nanoTime());
            while (alive()) {
                Thread.sleep(100);
                long now = System.nanoTime();
                sentinel.markHealthy(now);   // 哨兵的文件 I/O 只在这里（引擎线程），不在音频线程
                latency = wb.latency();
                warning = wasapiWarning(wb);
                String line = peakLog.onBlock(inputPeak, now);
                if (line != null) LOG.info("{} (backend=WASAPI, after input gain) {}", line, wb.stats());
                WasapiBackend.Health h = wb.health();
                if (h == WasapiBackend.Health.DISCONNECTED) {
                    status = "gui.riffcraft.device_disconnected";
                    LOG.warn("WASAPI device disconnected ({}): input='{}' output='{}'", wb.lastError(), wb.inputName(), wb.outputName());
                    return WaResult.DONE;
                }
                if (h != WasapiBackend.Health.OK) {
                    // 渲染事件 2 秒没来 / 采集 2 秒没数据 / 其他错误：与 OpenAL 采集卡住同样处理——重开一次，还不行就报告
                    boolean retry = wasapiStalls.onStall(false) == CaptureStallPolicy.Action.REOPEN;
                    LOG.warn("WASAPI stream {} ({}); {}", h, wb.lastError(), retry ? "reopening" : "giving up");
                    if (retry) return WaResult.REOPEN;
                    status = stalledStatusKey(backendName);
                    return WaResult.DONE;
                }
                wasapiStalls.onGoodBlock(now);
            }
            clean = true;
            return WaResult.DONE;
        } finally {
            if (clean && wb.pause()) {
                parkedWasapi = wb;
                parkedWasapiKey = key;
                devicesKept = true;
            } else {
                wb.close();
            }
            sentinel.disarm();
        }
    }

    private String wasapiWarning(WasapiBackend wb) {
        if (ig() > 0 && silence.silent(System.nanoTime())) return "gui.riffcraft.input_silent";
        return wb.warning();
    }

    /** 重试过还卡时的提示：建议换成另一个后端（OpenAL ↔ Java Sound）或关掉独占模式。 */
    static String stalledStatusKey(String backendName) {
        return switch (backendName) {
            case "OpenAL" -> "gui.riffcraft.input_stalled.openal";
            case "Java Sound" -> "gui.riffcraft.input_stalled.javasound";
            default -> "gui.riffcraft.input_stalled";
        };
    }

    private float ig() { return inputGain; }

    /** runWasapi 之外再兜一层：监视循环里的意外也不能传出去；已经开始演奏后出错就按错误结束，不再退回 OpenAL。 */
    private WaResult runWasapiSafely() {
        try {
            return runWasapi();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return WaResult.DONE;
        } catch (Throwable t) {
            status = t.getClass().getSimpleName() + ": " + t.getMessage();
            LOG.error("WASAPI engine loop failed", t);
            return WaResult.DONE;
        }
    }

    @Override
    public void run() {
        AudioBackend io = null;
        boolean cleanStop = false;
        silence.reset();
        try {
            fallbackReason = "";
            wasapiSummary = "";
            if (wasapiWanted()) {
                closeParkedOpenAl();   // 从 OpenAL 换到 WASAPI：暂存的 OpenAL 设备会占着声卡（独占模式打不开）
                wasapiStalls = new CaptureStallPolicy();
                WaResult r;
                do { r = runWasapiSafely(); } while (r == WaResult.REOPEN && alive());
                if (r != WaResult.NOT_STARTED) return;
            } else {
                if (parkedWasapi != null) closeParkedWasapi();   // 换成了别的后端（或 WASAPI 不再用）：暂存的 WASAPI 流不要了
                if (wasapiPath()) {
                    fallbackReason = wasapiDisabledByCrash
                            ? "WASAPI: disabled for this session (the previous session crashed in WASAPI)" : wasapiFailedReason;
                }
            }
            if (testBackendFactory == null && useCoreAudio(backendChoice)) {
                closeParked();   // 从 OpenAL 换到 CoreAudio：不再需要暂存的 OpenAL 设备
                CaResult r;
                do { r = runCoreAudio(); } while (r == CaResult.REOPEN && alive());
                if (r != CaResult.NOT_STARTED) return;
            }
            io = acquireBackend();
            backendName = io.name();
            String opened = io.openedInput();
            actualInput = opened != null ? opened : deviceName;
            actualOutput = outputDeviceName;
            warning = combinedWarning(io);

            sampleRate = DEFAULT_SAMPLE_RATE;
            resetDsp();
            float[] buf = new float[blockFrames];
            status = "OK";
            LOG.info("Audio started: backend={} input='{}' output='{}' block={} frames", io.name(),
                    deviceName.isEmpty() ? "default" : deviceName, outputDeviceName.isEmpty() ? "default" : outputDeviceName, blockFrames);

            boolean resumed = lastAcquireResumed;
            CaptureStallPolicy stalls = new CaptureStallPolicy();
            InputPeakLog peakLog = new InputPeakLog(System.nanoTime());
            int n = 0;
            while (alive()) {
                if (!io.readBlock(channel, inputGain, buf)) {
                    if (!alive()) break;
                    if (io.stalled()) {
                        // 采集卡住（设备没报断开）：从暂存恢复的 → 重开采集；新打开的 → 再重开一次；还卡就报告
                        if (stalls.onStall(resumed) == CaptureStallPolicy.Action.REOPEN) {
                            if (resumed) stallAfterResumeKeys.add(backendKey());
                            boolean captureOnly = io.reopenCapture();
                            LOG.warn("Input capture stalled (resumedFromPark={}); reopened {} of the {} backend",
                                    resumed, captureOnly ? "the capture device" : "everything", io.name());
                            if (!captureOnly) {
                                io.close();
                                io = null;
                                io = openBackend();
                            }
                            resumed = false;
                            if (!deviceName.isEmpty() && io.inputFellBack()) {
                                // 设定的输入设备重开时已经不在了（被拔掉、驱动没报断开）：当断开处理，不悄悄换成默认麦克风接着弹
                                LOG.warn("Input '{}' is gone after the capture stall (reopen fell back to the default input); treating it as disconnected", deviceName);
                                status = "gui.riffcraft.device_disconnected";
                                break;
                            }
                            backendName = io.name();
                            String reopened = io.openedInput();
                            actualInput = reopened != null ? reopened : deviceName;
                            silence.reset();
                            warning = combinedWarning(io);
                            continue;
                        }
                        status = stalledStatusKey(io.name());
                    } else {
                        status = "gui.riffcraft.device_disconnected";
                    }
                    break;
                }
                if (!alive()) break;
                long now = System.nanoTime();
                stalls.onGoodBlock(now);
                float pk = PcmCodec.peak(buf, blockFrames);
                String peakLine = peakLog.onBlock(pk, now);
                if (peakLine != null) LOG.info("{} (backend={}, after input gain) {}", peakLine, io.name(), io.outputStats());
                silence.onBlock(pk, now);
                inputPeak = Math.max(pk, inputPeak * 0.85f);

                ChainConfig c = config;
                gate.setThresholdDb(gateDb);
                gate.process(buf, blockFrames);
                runner.process(c, buf, blockFrames);
                ChainRunner.tap(buf, blockFrames, c.gainLeft(), c.gainRight(), outputVolume, sampleRate);
                io.writeBlock(buf, c.gainLeft() * outputVolume, c.gainRight() * outputVolume);
                if ((n++ & 15) == 0) { latency = io.latency(); warning = combinedWarning(io); }
            }
            cleanStop = !alive();   // 是被 stop()/重启叫停的，而不是设备断开
            if (!cleanStop) LOG.warn("Audio engine loop ended because of a device failure: status={} backend={} input='{}'",
                    status, io.name(), deviceName.isEmpty() ? "default" : deviceName);
        } catch (Exception e) {
            status = e.getClass().getSimpleName() + ": " + e.getMessage();
            LOG.error("Audio engine failed", e);
        } finally {
            if (io != null) {
                warning = combinedWarning(io);
                if (cleanStop) park(io); else io.close();
            }
            // 只有拥有者线程才能把引擎标记为停止，避免旧线程收尾时误停新启动的线程
            owner.compareAndSet(Thread.currentThread(), null);
        }
    }

}
