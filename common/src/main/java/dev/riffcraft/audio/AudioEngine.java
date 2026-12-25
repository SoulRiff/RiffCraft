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
import dev.riffcraft.audio.io.wasapi.WasapiMode;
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
    /**
     * "独占不稳定"锁定（null = 第一次用到时在配置目录里创建，与崩溃哨兵同一目录）；测试可以换成临时目录里的。
     * 只在引擎线程（WASAPI 路径）和"重试 WASAPI"按钮里创建；K 菜单每帧调的 {@link #wasapiNeedsRetry} 只读这个字段，不创建、不碰文件。
     */
    volatile dev.riffcraft.audio.io.wasapi.ExclusiveLockouts wasapiLockouts;
    /** 独占爆音看门狗开关（只有测试会关：假绑定层的循环没有真时钟，一直欠载）。 */
    volatile boolean wasapiWatchdog = true;
    /** 喂给看门狗的时钟（纳秒）；只有测试会换（加速 / 跳到 20 分钟）。 */
    volatile java.util.function.LongSupplier wasapiClock = System::nanoTime;
    /** K 菜单枚举设备用的哨兵（单独的锁文件：和流的哨兵互不干扰）；测试可换。 */
    CrashSentinel wasapiEnumSentinel;
    /** 仅测试用：K 菜单枚举设备用的绑定层（非空时不管是什么系统都走 WASAPI 列表）。 */
    java.util.function.Supplier<dev.riffcraft.audio.io.wasapi.WasapiApi> testWasapiApi;
    /** 仅测试用：备用（OpenAL / Java Sound）设备列表。 */
    java.util.function.Function<Boolean, List<String>> testFallbackLister;

    /** 端到端测试钩子（-Driffcraft.test.*）用：换成合成后端（跳过 CoreAudio/WASAPI/OpenAL/Java Sound）。 */
    public void setBackendOverride(java.util.function.Supplier<AudioBackend> factory) { testBackendFactory = factory; }

    /** 测试用：没有正在跑的 WASAPI 设备枚举。 */
    boolean wasapiListingIdle() { return wasapiEnumerating.isEmpty(); }

    /** 测试用：当前 DSP 采样率（跟着设备走）。 */
    float dspRate() { return sampleRate; }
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
    /** 采集设备可能开着（界面的麦克风标志用）：开设备之前就置 true，设备暂停 / 关闭之后才置 false，宁可多亮一会儿。 */
    private volatile boolean capturing;
    /** 暂存的 OpenAL 设备采集没停（stallAfterResumeKeys 里的那几套）。只在音频线程里访问。 */
    private boolean parkedCapturing;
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
    /** 正在跑的 WASAPI 的模式 / 周期（K 菜单状态行用）；没在用 WASAPI 时为 null。 */
    private volatile dev.riffcraft.audio.io.wasapi.WasapiNotice.Active wasapiActive;
    /** 本次游戏里最近一次 WASAPI 回退的原因类别（成功跑起来或 retryWasapi() 会清掉）。 */
    private volatile dev.riffcraft.audio.io.wasapi.WasapiNotice.Reason wasapiFallbackReason;
    /**
     * WASAPI 打不开的那套设置（backendKey+声道+独占开关）：本次游戏里不再重试，直接用 OpenAL，OpenAL 的预热/暂存照常
     * （否则每次开始演奏都要先关掉暂存的 OpenAL 再试 WASAPI，又回到"开设备卡画面"）。改设置或重启游戏会再试。
     */
    private volatile String wasapiFailedKey = "";
    private String wasapiFailedReason = "", lastWasapiKey = "";
    /** 本次游戏里 WASAPI 打开失败过（K 菜单改列 OpenAL 的设备）；retryWasapi() 清掉。 */
    private volatile boolean wasapiFailedThisSession;
    private volatile java.util.function.Supplier<String> minecraftOutputDevice = () -> "";
    private CaptureStallPolicy wasapiStalls = new CaptureStallPolicy();
    /** 这次 runWasapi 是不是重开（卡住 / 断开之后）：重开失败就报告，不退回 OpenAL。 */
    enum Reopen { NONE, STALL, DISCONNECT, WATCHDOG, DEFAULT_DEVICE, SLOW_RENDER }
    /** 看门狗刚锁定了哪个设备（界面提示一次后清掉）。 */
    private final java.util.concurrent.atomic.AtomicReference<UnstableNotice> wasapiUnstableNotice = new java.util.concurrent.atomic.AtomicReference<>();

    /** 看门狗提示（聊天栏一次）：设备名 + 按实际结果选的语言键（共享低延迟 / 共享 / OpenAL）。 */
    public record UnstableNotice(String device, String messageKey) {}
    private Reopen wasapiReopen = Reopen.NONE;
    /** 输出设备名 → 独占渲染周期下限（ms），只在本次游戏里：更短的周期声卡取得太慢（一直断续）。 */
    private final java.util.Map<String, Integer> renderFloorsMs = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 声卡在 periodMs 的独占周期下取得太慢：下一个要试的周期（ms），0 = 不再试独占。triedMs = 这个设备已经用过的下限（没有为 0）：
     * 驱动可能把 5 ms 对齐成更短的周期，只看实际周期会一直重开成同一个，所以每次都必须比用过的下限更长。
     */
    static int nextRenderFloorMs(double periodMs, int triedMs) {
        double p = Math.max(periodMs, triedMs);
        return p < 4.9 ? 5 : p < 9.9 ? 10 : 0;
    }
    /** 看门狗触发后、重开结果出来之前：被怪的是哪一侧、哪个设备（引擎线程用）。 */
    private boolean wdCapture;
    private String wdDevice;
    private boolean wasapiDisconnectReopenUsed;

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

    /** 非 WASAPI 的输入设备列表（CoreAudio / OpenAL / Java Sound）。Windows 上的 WASAPI 列表见 {@link #inputDevices}。 */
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

    // ---- K 菜单设备列表（WASAPI：异步枚举 + 缓存，渲染线程最多等 300 ms，不会被卡 3 秒） ----
    private final java.util.Map<Boolean, List<String>> wasapiDeviceCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<Boolean> wasapiEnumerating = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Object wasapiCacheLock = new Object();
    private int wasapiEnumArmed;
    /** 枚举超时过一次：本次游戏里 K 菜单一直用 OpenAL 的列表，不再起可能又卡住的枚举。 */
    private volatile boolean wasapiEnumTimedOut;
    long wasapiEnumTimeoutMs = 3000;   // 测试可调
    static final long DEVICE_LIST_WAIT_MS = 300;

    /** K 菜单的输入设备列表。Windows 上 auto / wasapi 列 WASAPI 的设备名（崩溃过或本次失败过就列 OpenAL 的）。 */
    public List<String> inputDevices(String backend) { return devices(backend, true); }

    public List<String> outputDevices(String backend) { return devices(backend, false); }

    private List<String> devices(String backend, boolean input) {
        boolean wasapi = testWasapiApi != null ? !"openal".equals(backend) && !"javasound".equals(backend) : useWasapi(backend);
        if (wasapi) {
            try {
                wasapiSentinel();   // 第一次：检查上次有没有在 WASAPI 里崩溃
                if (!wasapiDisabledByCrash && !wasapiFailedThisSession && !wasapiEnumTimedOut) {
                    refreshWasapiDevices(input);
                    List<String> c = wasapiDeviceCache.get(input);
                    if (c == null) {
                        long end = System.nanoTime() + DEVICE_LIST_WAIT_MS * 1_000_000L;
                        synchronized (wasapiCacheLock) {
                            while ((c = wasapiDeviceCache.get(input)) == null && wasapiEnumerating.contains(input)) {
                                long left = (end - System.nanoTime()) / 1_000_000L;
                                if (left <= 0) break;
                                wasapiCacheLock.wait(left);
                            }
                        }
                    }
                    if (c != null) return c;
                }
            } catch (Throwable t) {
                LOG.warn("WASAPI device list failed", t);
            }
        }
        if (testFallbackLister != null) return testFallbackLister.apply(input);
        return input ? listInputDevices(backend) : listOutputDevices(backend);
    }

    /** 在后台线程上枚举（崩溃哨兵武装着），完成后更新缓存；同一方向同时只跑一个。 */
    private void refreshWasapiDevices(boolean input) {
        if (!wasapiEnumerating.add(input)) return;
        dev.riffcraft.audio.io.wasapi.WasapiApi api = testWasapiApi != null ? testWasapiApi.get()
                : new dev.riffcraft.audio.io.wasapi.NativeWasapiApi();
        Thread t = new Thread(() -> {
            boolean finished = false;
            try {
                armEnumSentinel();
                wasapiDeviceCache.put(input, List.copyOf(WasapiBackend.listDevices(api, input, wasapiEnumTimeoutMs)));
                finished = true;
            } catch (Throwable e) {
                // 超时（原生调用卡住）：哨兵留着武装——如果接着崩溃，下次启动能发现；正常退出时关闭钩子会解除
                finished = !(e.getMessage() != null && e.getMessage().contains("timed out"));
                if (!finished) wasapiEnumTimedOut = true;
                LOG.warn("WASAPI device list failed: {}", e.toString());
            } finally {
                if (finished) disarmEnumSentinel();
                wasapiEnumerating.remove(input);
                synchronized (wasapiCacheLock) { wasapiCacheLock.notifyAll(); }
            }
        }, "RiffCraft-WASAPI-List");
        t.setDaemon(true);
        t.start();
    }

    /** 输入、输出两个枚举可能同时在跑：计数，第一个武装、最后一个解除。 */
    private synchronized void armEnumSentinel() {
        wasapiSentinel();   // 确保已创建、已检查残留
        if (wasapiEnumArmed++ == 0) wasapiEnumSentinel.beforeInit();
    }

    private synchronized void disarmEnumSentinel() {
        if (wasapiEnumArmed > 0 && --wasapiEnumArmed == 0) wasapiEnumSentinel.disarm();
    }

    /** K 菜单"重试 WASAPI"按钮：清掉本次游戏里的失败记录和崩溃保护的禁用（下次开始演奏 / 重启引擎时生效）。 */
    public void retryWasapi() {
        wasapiDisabledByCrash = false;   // 玩家主动重试：本次游戏里不再按"上次崩溃"禁用
        wasapiLockouts().clear();        // 也清掉看门狗的"独占不稳定"锁定（存盘的那份也删掉）
        renderFloorsMs.clear();
        wasapiUnstableNotice.set(null);
        wasapiEnumTimedOut = false;
        clearWasapiFailure();
    }

    /** 清掉本次游戏里的失败记录（崩溃保护的禁用不动）：改了独占开关等设置之后重新试 WASAPI。 */
    public void clearWasapiFailure() {
        wasapiFailedKey = "";
        wasapiFailedThisSession = false;
        wasapiFallbackReason = null;
        wasapiDeviceCache.clear();
    }

    /** Minecraft 声音设置里的输出设备（"" = 系统默认）：WASAPI 渲染不在这个设备上独占。 */
    public void setMinecraftOutputDevice(java.util.function.Supplier<String> source) {
        minecraftOutputDevice = source == null ? () -> "" : source;
    }

    /**
     * Minecraft 自己的声音引擎（客户端由 ClientAudio 提供；测试里是假的）。用途：Windows 默认播放设备换到吉他独占着的设备上时，
     * Minecraft 先察觉、在那个设备上重启声音失败（"Turning off sounds &amp; music"，loaded=false），之后它不会自己再试
     * （它记下了新的默认设备名，下次比较时"没变"）。引擎把吉他输出改成共享之后替它重启一次。
     */
    public interface MinecraftSound {
        boolean loaded();
        void reload();
        /** 在客户端主线程上执行（SoundManager 只能在那里动）。 */
        void onClientThread(Runnable r);
    }

    private volatile MinecraftSound minecraftSound;

    public void setMinecraftSound(MinecraftSound s) { minecraftSound = s; }

    /** 只有"默认设备挪到独占渲染上"的重开、而且重开后渲染不再独占时，才去看 Minecraft 的声音引擎。 */
    static boolean shouldRestartMinecraftSound(Reopen reopen, dev.riffcraft.audio.io.wasapi.WasapiMode render) {
        return reopen == Reopen.DEFAULT_DEVICE && render != null && render != dev.riffcraft.audio.io.wasapi.WasapiMode.EXCLUSIVE;
    }

    /** 客户端线程上：声音引擎关着才重启（开着时重启会把所有声音掐断一下）。返回是否重启了；出错不抛。 */
    static boolean restartMinecraftSoundIfOff(MinecraftSound s) {
        try {
            if (s.loaded()) return false;
            LOG.info("Minecraft's sound engine is off (it failed to start on the default playback device while the guitar "
                    + "output held it exclusively); the guitar output is shared now, restarting Minecraft's sound once");
            s.reload();
            return true;
        } catch (Throwable t) {
            LOG.warn("Could not restart Minecraft's sound engine: {}", t.toString());
            return false;
        }
    }

    private void requestMinecraftSoundRestart() {
        MinecraftSound s = minecraftSound;
        if (s == null) return;
        try {
            s.onClientThread(() -> restartMinecraftSoundIfOff(s));
        } catch (Throwable t) {
            LOG.warn("Could not schedule a restart of Minecraft's sound engine: {}", t.toString());
        }
    }

    private String minecraftDevice() {
        try {
            String d = minecraftOutputDevice.get();
            return d == null ? "" : d;
        } catch (Throwable t) {
            return "";
        }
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

    /** 采集设备是不是开着：演奏、测试输入、预热打开设备的那一下，以及停下后采集仍不停的那几套设备。 */
    public boolean capturing() { return capturing; }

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

    /** 这个后端设置在当前系统上会不会先走 WASAPI（只有 Windows 的 auto / wasapi）。 */
    public static boolean usesWasapi(String backend) { return useWasapi(backend); }

    /** K 菜单"重试 WASAPI"按钮要不要显示：本次失败过，或者被崩溃保护禁用了。 */
    public boolean wasapiNeedsRetry() {
        if (wasapiFailedThisSession || wasapiDisabledByCrash) return true;
        if (!wasapiPath()) return false;   // 不走 WASAPI：锁定与它无关（也不去读文件）
        var l = wasapiLockouts;            // 渲染线程：只读已经由引擎线程创建好的，不在这里创建 / 读盘
        return l != null && !l.isEmpty();
    }

    /** 看门狗锁定了某设备的独占、且重开有了结果（共享低延迟 / 共享 / OpenAL）：返回提示一次（聊天栏用），之后 null。 */
    public UnstableNotice takeWasapiUnstableNotice() { return wasapiUnstableNotice.getAndSet(null); }

    /** 看门狗重开后被怪那一侧的实际模式 → 提示的语言键（null = 退回了 OpenAL）。 */
    static String unstableMessageKey(WasapiMode mode) {
        if (mode == null || mode == WasapiMode.OPENAL) return "message.riffcraft.wasapi_unstable.openal";
        if (mode == WasapiMode.SHARED) return "message.riffcraft.wasapi_unstable.shared";
        return "message.riffcraft.wasapi_unstable";   // 共享低延迟（正常结果）
    }

    /** 第一次用到时按配置目录创建（没有配置目录就只在内存里）。 */
    synchronized dev.riffcraft.audio.io.wasapi.ExclusiveLockouts wasapiLockouts() {
        if (wasapiLockouts == null) {
            java.nio.file.Path dir = null;
            try {
                dir = dev.riffcraft.platform.Platform.get().configDir();
            } catch (Throwable t) {
                LOG.warn("No config directory for the WASAPI exclusive lock-outs; keeping them in memory only", t);
            }
            wasapiLockouts = new dev.riffcraft.audio.io.wasapi.ExclusiveLockouts(
                    dir == null ? null : dir.resolve(dev.riffcraft.audio.io.wasapi.ExclusiveLockouts.FILE_NAME));
        }
        return wasapiLockouts;
    }

    /** K 菜单状态行：只读几个 volatile 字段，渲染线程可以随便调。 */
    public dev.riffcraft.audio.io.wasapi.WasapiNotice.State wasapiState() {
        if (wasapiDisabledByCrash)
            return new dev.riffcraft.audio.io.wasapi.WasapiNotice.State(dev.riffcraft.audio.io.wasapi.WasapiNotice.Kind.FALLBACK, null, 0,
                    dev.riffcraft.audio.io.wasapi.WasapiNotice.Reason.CRASH);
        var a = wasapiActive;
        if (a != null && isRunning())
            return new dev.riffcraft.audio.io.wasapi.WasapiNotice.State(dev.riffcraft.audio.io.wasapi.WasapiNotice.Kind.ACTIVE, a,
                    latency.totalMs(), null);
        var r = wasapiFallbackReason;
        if (r != null)
            return new dev.riffcraft.audio.io.wasapi.WasapiNotice.State(dev.riffcraft.audio.io.wasapi.WasapiNotice.Kind.FALLBACK, null, 0, r);
        return dev.riffcraft.audio.io.wasapi.WasapiNotice.State.IDLE;
    }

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
            if (mode != Mode.PLAY) {
                capturing = parkedCapturing;
                owner.compareAndSet(me, null);
            }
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
            capturing = true;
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
        boolean keep = stallAfterResumeKeys.contains(backendKey());
        io.keepCaptureWhilePaused(keep);
        if (io.pause()) {
            parkedCapturing = keep;
            if (keep) LOG.info("Input capture stays open after stopping (it stalled once after a restart on this device); the microphone icon stays on");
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
        parkedCapturing = false;
        closeParkedWasapi();
    }

    private void closeParkedOpenAl() {
        AudioBackend b = parked;
        parked = null;
        devicesKept = parkedWasapi != null;
        if (b != null) b.close();
        parkedCapturing = false;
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
            parkedCapturing = false;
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
        AmpSim.warmUp(sampleRate);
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
        gains[0] = c.monitorLeft(outputVolume);
        gains[1] = c.monitorRight(outputVolume);
        ChainRunner.tap(c, buf, n, outputVolume, sampleRate);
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

    /** 暂存的 WASAPI 流只在这些都没变时恢复；Minecraft 的设备也在里面（它决定渲染能不能独占）。 */
    private String wasapiKey() {
        // 锁定集合的版本也在里面：锁定 / 重试之后不恢复按旧模式开的暂存流
        return backendKey() + "|" + channel + "|" + wasapiExclusive.getAsBoolean() + "|" + minecraftDevice()
                + "|x" + wasapiLockouts().revision();
    }

    /** 第一次用到时创建哨兵并检查上次有没有崩溃（consumeLeftOver 一定在任何 beforeInit 之前）。 */
    private synchronized CrashSentinel wasapiSentinel() {
        if (wasapiSentinel == null || wasapiEnumSentinel == null) {
            java.nio.file.Path dir = null;
            try {
                dir = dev.riffcraft.platform.Platform.get().configDir();
            } catch (Throwable t) {
                LOG.warn("No config directory for the WASAPI crash sentinel; running without it", t);
            }
            if (wasapiSentinel == null)
                wasapiSentinel = new CrashSentinel(dir == null ? null : dir.resolve("riffcraft-wasapi.lock"), System::nanoTime);
            if (wasapiEnumSentinel == null)
                wasapiEnumSentinel = new CrashSentinel(dir == null ? null : dir.resolve("riffcraft-wasapi-enum.lock"), System::nanoTime);
        }
        if (!wasapiCrashChecked) {
            wasapiCrashChecked = true;
            CrashSentinel s = wasapiSentinel, e = wasapiEnumSentinel;
            boolean stream = s.consumeLeftOver(), list = e.consumeLeftOver();   // 两个都要消费掉
            if (stream || list) {
                wasapiDisabledByCrash = true;
                LOG.warn("The previous session crashed while WASAPI was {}; using OpenAL for this session",
                        stream ? "starting or running" : "listing devices");
            }
            try {   // 正常退出游戏时不要留下锁文件被误判为崩溃；原生崩溃不会跑这个钩子
                Runtime.getRuntime().addShutdownHook(new Thread(() -> { s.disarm(); e.disarm(); }, "RiffCraft-WASAPI-Sentinel"));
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
                wb.exclusiveLockouts(wasapiLockouts().keys());
                wb.exclusiveRenderFloors(renderFloorsMs);
                wb.open(new WasapiBackend.Options(deviceName, outputDeviceName, blockFrames, channel,
                        wasapiExclusive.getAsBoolean(), minecraftDevice(), wasapiReopen != Reopen.NONE));
            }
            sampleRate = (float) wb.sampleRate();
            resetDsp();
            wb.start(this::processRealtime);
        } catch (Throwable t) {
            if (wb != null) {
                try { wb.close(); } catch (Throwable ignored) { /* 已经在失败路径上 */ }
            }
            sentinel.disarm();
            wasapiSummary = "";
            wasapiActive = null;
            if (wasapiReopen == Reopen.STALL || wasapiReopen == Reopen.DISCONNECT) {
                // 卡住 / 断开后重开失败：照实报告，不悄悄换成 OpenAL，也不锁定 WASAPI（插回去再开始就好）
                status = wasapiReopen == Reopen.DISCONNECT ? "gui.riffcraft.device_disconnected" : stalledStatusKey("WASAPI");
                LOG.warn("WASAPI reopen after {} failed: {}", wasapiReopen, t.getMessage());
                return WaResult.DONE;
            }
            if (wasapiReopen == Reopen.WATCHDOG) {   // 看门狗之后的重开失败：照实提示"改用 OpenAL"
                wasapiUnstableNotice.set(new UnstableNotice(wdDevice, unstableMessageKey(null)));
                wasapiReopen = Reopen.NONE;
            }
            if (t instanceof WasapiBackend.WasapiException) LOG.warn("WASAPI backend failed, falling back to OpenAL: {}", t.getMessage());
            else LOG.warn("WASAPI backend failed, falling back to OpenAL", t);
            fallbackReason = "WASAPI: " + t.getMessage();
            var cat = dev.riffcraft.audio.io.wasapi.WasapiNotice.categorize(t.getMessage());
            wasapiFallbackReason = cat != null ? cat : dev.riffcraft.audio.io.wasapi.WasapiNotice.Reason.ERROR;
            wasapiFailedThisSession = true;
            if (t instanceof WasapiBackend.WasapiException we && we.hang()) {
                // 只有卡死（音频线程不应答）才在本次游戏里锁定这套设置：再试可能又卡住，而每次都要等超时
                wasapiFailedKey = key;
                wasapiFailedReason = fallbackReason;
            }
            return WaResult.NOT_STARTED;
        }
        if (wasapiReopen == Reopen.WATCHDOG)   // 重开成功了才提示，措辞按被怪那一侧的实际模式（共享低延迟 / 共享）
            wasapiUnstableNotice.set(new UnstableNotice(wdDevice, unstableMessageKey(wdCapture ? wb.captureMode() : wb.renderMode())));
        if (shouldRestartMinecraftSound(wasapiReopen, wb.renderMode())) requestMinecraftSoundRestart();
        wasapiReopen = Reopen.NONE;
        backendName = "WASAPI";
        actualInput = wb.inputName();
        actualOutput = wb.outputName();
        wasapiSummary = wb.modeSummary();
        wasapiFallbackReason = null;
        wasapiFailedThisSession = false;   // 之后成功了：重试按钮收起，K 菜单设备列表回到 WASAPI 的
        wasapiActive = new dev.riffcraft.audio.io.wasapi.WasapiNotice.Active(wb.captureMode(), wb.renderMode(),
                wb.periodFrames() * 1000.0 / wb.sampleRate(),
                dev.riffcraft.audio.io.wasapi.WasapiNotice.degradeReason(wb.captureChain(), wb.renderChain()));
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
                    // DEVICE_INVALIDATED 也可能是格式改了 / 被别的程序独占：先按名字重开一次，找不到才算真的拔掉了
                    if (!wasapiDisconnectReopenUsed) {
                        wasapiDisconnectReopenUsed = true;
                        wasapiReopen = Reopen.DISCONNECT;
                        LOG.warn("WASAPI device invalidated ({}): input='{}' output='{}'; reopening by name once",
                                wb.lastError(), wb.inputName(), wb.outputName());
                        return WaResult.REOPEN;
                    }
                    status = "gui.riffcraft.device_disconnected";
                    LOG.warn("WASAPI device disconnected ({}): input='{}' output='{}'", wb.lastError(), wb.inputName(), wb.outputName());
                    return WaResult.DONE;
                }
                if (h != WasapiBackend.Health.OK) {
                    // 渲染事件 2 秒没来 / 采集 2 秒没数据 / 其他错误：与 OpenAL 采集卡住同样处理——重开一次，还不行就报告
                    boolean retry = wasapiStalls.onStall(false) == CaptureStallPolicy.Action.REOPEN;
                    LOG.warn("WASAPI stream {} ({}); {}", h, wb.lastError(), retry ? "reopening" : "giving up");
                    if (retry) {
                        wasapiReopen = Reopen.STALL;
                        return WaResult.REOPEN;
                    }
                    status = stalledStatusKey(backendName);
                    return WaResult.DONE;
                }
                wasapiStalls.onGoodBlock(now);
                if (wb.renderDefaultConflict()) {
                    // 独占着的输出设备变成了系统默认播放设备，而 Minecraft 跟随默认：游戏的声音会被挤掉。
                    // 按原来的重开路径重开（这时渲染不会再独占）；不锁定，换回去之后下次打开 / 重试照样能独占
                    LOG.warn("WASAPI: the Windows default playback device is now '{}', which the guitar output holds exclusively "
                            + "while Minecraft follows the default device; reopening the guitar output in shared mode", wb.outputName());
                    wasapiReopen = Reopen.DEFAULT_DEVICE;
                    return WaResult.REOPEN;
                }
                if (wasapiWatchdog && wb.pollWatchdog(wasapiClock.getAsLong())) {
                    WasapiBackend.SlowRender sr = wb.slowRender();
                    if (sr != null) {
                        // 声卡在这个独占周期下取得太慢、一直丢声音：先换更长的独占周期，10 ms 还不行才锁定独占、改共享
                        int next = nextRenderFloorMs(sr.periodMs(), renderFloorsMs.getOrDefault(sr.device(), 0));
                        LOG.warn("WASAPI exclusive render on '{}' plays only {}% of the sound at a {} ms period; {}", sr.device(),
                                Math.round(sr.ratio() * 100), String.format(java.util.Locale.ROOT, "%.2f", sr.periodMs()),
                                next > 0 ? "reopening with " + next + " ms" : "locked out exclusive for this device, reopening in shared mode");
                        if (next > 0) {
                            renderFloorsMs.put(sr.device(), next);
                            wasapiReopen = Reopen.SLOW_RENDER;
                        } else {
                            wasapiLockouts().lockForSession(false, sr.device());   // 可能是玩了很久才开始的：不存盘（同裁定 I2）
                            wdCapture = false;
                            wdDevice = sr.device();
                            wasapiReopen = Reopen.WATCHDOG;
                        }
                        return WaResult.REOPEN;
                    }
                    // 独占能开、却一直爆音（驱动合并事件 / 每包 DATA_DISCONTINUITY）：锁定这个设备的这一侧，走原来的重开路径
                    WasapiBackend.WatchdogTrip tr = wb.watchdogTrip();
                    // 只在流开始的头 15 s 内会触发（ExclusiveWatchdog.ACTIVE_NS，裁定 I2），所以这里总是"早期"触发、可以存盘。
                    // 设备名为空：锁定只在本次游戏里（存盘了下次读回也会被跳过，反而每次启动都重新触发、重新提示；终审 M2）
                    if (!dev.riffcraft.audio.io.wasapi.ExclusiveLockouts.persistable(tr.device()))
                        LOG.warn("WASAPI watchdog: the unstable {} device has no name; locking out exclusive for this session only (not saved)",
                                tr.capture() ? "capture" : "render");
                    wasapiLockouts().lock(tr.capture(), tr.device());
                    LOG.warn("WASAPI exclusive {} on '{}' is unstable: {} real glitches + {} underruns in {} s ({} render periods; "
                                    + "limit {} events or >{}% with at least {}); locked out exclusive for this device and side, reopening "
                                    + "(K menu: Retry WASAPI to try exclusive again)",
                            tr.capture() ? "capture" : "render", tr.device(), tr.glitches(), tr.underruns(),
                            String.format(java.util.Locale.ROOT, "%.1f", tr.windowSeconds()), tr.periods(),
                            dev.riffcraft.audio.io.wasapi.ExclusiveWatchdog.MAX_EVENTS,
                            (int) Math.round(dev.riffcraft.audio.io.wasapi.ExclusiveWatchdog.MAX_EVENT_RATE * 100),
                            dev.riffcraft.audio.io.wasapi.ExclusiveWatchdog.MIN_EVENTS_FOR_RATE);
                    wdCapture = tr.capture();   // 提示等重开有了结果再发（终审 M4）
                    wdDevice = tr.device() == null ? "" : tr.device();
                    wasapiReopen = Reopen.WATCHDOG;
                    return WaResult.REOPEN;
                }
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
            capturing = true;
            fallbackReason = "";
            wasapiSummary = "";
            wasapiActive = null;
            if (wasapiPath()) {
                String k = wasapiKey();
                if (!k.equals(lastWasapiKey)) {   // 玩家改了后端 / 独占开关 / 设备 / 缓冲：解除"卡死"锁定
                    lastWasapiKey = k;
                    wasapiFailedKey = "";
                }
            }
            if (wasapiWanted()) {
                closeParkedOpenAl();   // 从 OpenAL 换到 WASAPI：暂存的 OpenAL 设备会占着声卡（独占模式打不开）
                wasapiStalls = new CaptureStallPolicy();
                wasapiReopen = Reopen.NONE;
                wasapiDisconnectReopenUsed = false;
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
                ChainRunner.tap(c, buf, blockFrames, outputVolume, sampleRate);
                io.writeBlock(buf, c.monitorLeft(outputVolume), c.monitorRight(outputVolume));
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
            capturing = parkedCapturing;
            // 只有拥有者线程才能把引擎标记为停止，避免旧线程收尾时误停新启动的线程
            owner.compareAndSet(Thread.currentThread(), null);
        }
    }

}
