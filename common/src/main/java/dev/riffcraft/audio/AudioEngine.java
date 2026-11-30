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
import java.util.List;

/**
 * 实时音频引擎：声卡输入 → 噪声门 → 效果器链 → 箱头/箱体 → 立体声输出。
 * 在独立线程运行，和游戏主线程之间只通过 volatile 快照交换数据。
 */
public final class AudioEngine implements Runnable {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    /** 仅测试用：非空时用它创建后端（跳过 CoreAudio/OpenAL/Java Sound）。 */
    java.util.function.Supplier<AudioBackend> testBackendFactory;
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

    public static List<String> listInputDevices(String backend) {
        if (useCoreAudio(backend)) {
            try { return CoreAudioBackend.listInputDevices(); } catch (Throwable t) { LOG.warn("CoreAudio device list failed", t); }
        }
        if (!"javasound".equals(backend)) {
            try { return OpenAlBackend.listInputDevices(); } catch (Throwable t) { LOG.warn("OpenAL device list failed", t); }
        }
        return JavaSoundBackend.listInputDevices();
    }

    public static List<String> listOutputDevices(String backend) {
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
        if (testBackendFactory != null) return true;
        return !"javasound".equals(backendChoice) && !useCoreAudio(backendChoice);
    }

    private void warm() {
        if (!needsWarmBackend()) { closeParked(); return; }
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

    /** 重试过还卡时的提示：建议换成另一个后端（OpenAL ↔ Java Sound）或关掉独占模式。 */
    static String stalledStatusKey(String backendName) {
        return switch (backendName) {
            case "OpenAL" -> "gui.riffcraft.input_stalled.openal";
            case "Java Sound" -> "gui.riffcraft.input_stalled.javasound";
            default -> "gui.riffcraft.input_stalled";
        };
    }

    private float ig() { return inputGain; }

    @Override
    public void run() {
        AudioBackend io = null;
        boolean cleanStop = false;
        silence.reset();
        try {
            fallbackReason = "";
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
