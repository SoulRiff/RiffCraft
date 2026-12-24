package dev.riffcraft.jam.client;

import dev.riffcraft.audio.io.wasapi.CrashSentinel;
import dev.riffcraft.audio.io.wasapi.WasapiApi;
import dev.riffcraft.audio.io.wasapi.WasapiIds;
import dev.riffcraft.audio.io.wasapi.WasapiRemoteStream;
import dev.riffcraft.test.TestConfig;
import dev.riffcraft.test.TestHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * 远程混音输出用哪种设备：Windows 上走 WASAPI 路径时（与 AudioEngine 同一条件：后端 auto / wasapi、64 位 Windows）
 * 用 WASAPI 共享模式（{@link WasapiRemoteStream}），否则用 OpenAL Soft（Mac / Linux 不变）。
 *
 * <ul>
 *   <li>WASAPI 打开失败：记一次日志，这一次就改开 OpenAL，并且本次游戏里不再试（{@link #fallback}）；</li>
 *   <li>崩溃哨兵（单独的锁文件 riffcraft-wasapi-remote.lock）：打开前写锁，稳定 5 秒后（主线程 {@link #tick}）删；
 *       下次启动发现残留 = 上次在 WASAPI 远程输出里崩溃 → 本次游戏用 OpenAL；</li>
 *   <li>"重试 WASAPI"（{@link #retry}）清掉上面两种，并恢复共享低延迟。</li>
 * </ul>
 * {@link #get} 在输出线程上调（每次打开设备一次）。
 */
public final class RemoteOutputSelector implements Supplier<RemoteMixOutput.Device> {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    public static final String LOCK_FILE = "riffcraft-wasapi-remote.lock";
    public static final String WASAPI_LABEL = "WASAPI-shared", OPENAL_LABEL = "OpenAL-Soft";

    private final BooleanSupplier wasapiPath;
    private final Supplier<WasapiApi> api;
    private final Supplier<Path> lockPath;
    private final Supplier<RemoteMixOutput.Device> openal;

    private final java.util.function.IntSupplier blockFrames;
    /** 测试钩子 remoteOut 的规格（null = 没设）。 */
    private volatile Supplier<String> forcedDevice = () -> null;
    private volatile CrashSentinel sentinel;
    private boolean crashChecked;
    /** 本次游戏里 WASAPI 打开失败过：之后都用 OpenAL（"重试 WASAPI"清掉）。 */
    private volatile boolean fallback;
    /** 上次游戏在 WASAPI 远程输出里崩溃（哨兵残留）：本次游戏用 OpenAL（"重试 WASAPI"清掉）。 */
    private volatile boolean disabledByCrash;
    /** 共享低延迟饿到顶了：之后用普通共享（更深的缓冲）。"重试 WASAPI"清掉。 */
    private volatile boolean plainShared;
    private volatile String fallbackReason = "";
    private volatile String active = "";
    private boolean warned;
    /** 本次游戏里 WASAPI 远程输出成功打开过（之后的失败是"重开"，暂时性的不粘住）。 */
    private volatile boolean everOpened;
    /** 连续的"坏重开"：卡住，或打开后一次健康唤醒都没有就出错。到 {@link #MAX_BAD_REOPENS} 就回退 OpenAL（"stalled"）。 */
    private volatile int badReopens;
    static final int MAX_BAD_REOPENS = 3;
    /** 这么多次正常的渲染唤醒之后清零 {@link #badReopens}（10 ms 周期约 1 秒）。 */
    static final int HEALTHY_WAKES = 100;
    /** 打开时设备被占用（DEVICE_IN_USE）：每秒重试这么多次（约 30 s），之后才走普通的回退。打开成功清零。 */
    static final int MAX_IN_USE_RETRIES = 30;
    private volatile int inUseRetries;

    /**
     * @param wasapiPath 这次要不要走 WASAPI（Windows + 后端 auto/wasapi）
     * @param lockPath   哨兵锁文件（null = 没有哨兵）；第一次需要时才取
     * @param openal     OpenAL 设备（回退 / 非 Windows）
     */
    public RemoteOutputSelector(BooleanSupplier wasapiPath, Supplier<WasapiApi> api, Supplier<Path> lockPath,
                                Supplier<RemoteMixOutput.Device> openal) {
        this(wasapiPath, api, lockPath, openal, () -> WasapiRemoteStream.DEFAULT_REQUEST_FRAMES);
    }

    /** @param blockFrames 主引擎的块大小（ClientConfig audio.bufferFrames）：共享低延迟要同一个周期，不另定引擎周期 */
    public RemoteOutputSelector(BooleanSupplier wasapiPath, Supplier<WasapiApi> api, Supplier<Path> lockPath,
                                Supplier<RemoteMixOutput.Device> openal, java.util.function.IntSupplier blockFrames) {
        this.blockFrames = blockFrames;
        this.wasapiPath = wasapiPath;
        this.api = api;
        this.lockPath = lockPath;
        this.openal = openal;
    }

    @Override
    public RemoteMixOutput.Device get() {
        if (wantWasapi()) return new WasapiDevice();
        return openal.get();
    }

    private boolean wantWasapi() {
        boolean path;
        try {
            path = wasapiPath.getAsBoolean();
        } catch (Throwable t) {
            path = false;
        }
        if (!path || fallback) return false;
        checkCrash();
        return !disabledByCrash;
    }

    private synchronized void checkCrash() {
        if (crashChecked) return;
        crashChecked = true;
        Path p;
        try {
            p = lockPath.get();
        } catch (Throwable t) {
            p = null;
        }
        CrashSentinel s = new CrashSentinel(p, System::nanoTime);
        if (s.consumeLeftOver()) {
            disabledByCrash = true;
            LOG.warn("The previous session crashed while the WASAPI remote-player output was starting or running; "
                    + "using OpenAL for other players this session (K menu: Retry WASAPI to try again)");
        }
        sentinel = s;
        try {   // 正常退出不要留下锁文件；原生崩溃不会跑这个钩子
            Runtime.getRuntime().addShutdownHook(new Thread(s::disarm, "RiffCraft-WASAPI-Remote-Sentinel"));
        } catch (Throwable ignored) {
            // JVM 正在退出
        }
    }

    /** "重试 WASAPI"：清掉本次游戏的回退、崩溃禁用和"普通共享"降级。下次打开设备时生效。 */
    public void retry() {
        fallback = false;
        disabledByCrash = false;
        plainShared = false;
        fallbackReason = "";
        warned = false;
        badReopens = 0;
        inUseRetries = 0;
    }

    /** 主线程每 tick：WASAPI 稳定跑满 5 秒后删掉哨兵锁（文件 I/O 不在输出线程上做）。 */
    public void tick(long nowNanos) {
        CrashSentinel s = sentinel;
        if (s != null && WASAPI_LABEL.equals(active)) s.markHealthy(nowNanos);
    }

    /** K 菜单"重试 WASAPI"要不要显示：远程输出回退过或被崩溃保护禁用了。 */
    public boolean needsRetry() { return fallback || disabledByCrash; }

    public boolean fallback() { return fallback; }

    public boolean disabledByCrash() { return disabledByCrash; }

    public boolean plainShared() { return plainShared; }

    public String fallbackReason() { return fallbackReason; }

    /** 当前打开的是哪种（{@link #WASAPI_LABEL} / {@link #OPENAL_LABEL} / "" = 没开）。 */
    public String active() { return active; }

    int badReopens() { return badReopens; }

    /** 测试钩子 -Driffcraft.test.remoteOut（见 {@link RemoteOutHook}）。 */
    public void forcedDevice(Supplier<String> spec) { forcedDevice = spec == null ? () -> null : spec; }

    /** rc-test backend 行的 mode 部分。 */
    static String backendMode(String mode, int period, int buffer, boolean bluetooth) {
        return mode + "(period=" + period + " buffer=" + buffer + ")" + (bluetooth ? " " + WasapiRemoteStream.BLUETOOTH_NOTE : "");
    }

    private void stickyFallback(String reason) {
        fallback = true;
        fallbackReason = reason;
        if (!warned) {
            warned = true;
            LOG.warn("Remote player audio: WASAPI shared output failed ({}); using OpenAL for this session", reason);
        }
    }

    /** 测试用：哨兵（检查过残留之后才有）。 */
    CrashSentinel sentinel() { return sentinel; }

    // ---------------------------------------------------------------- WASAPI 设备

    /** 一次打开的 WASAPI 远程输出；打开失败时就地换成 OpenAL（委托）。只在输出线程上用。 */
    final class WasapiDevice implements RemoteMixOutput.Device {
        private WasapiRemoteStream stream;
        private RemoteMixOutput.Device delegate;
        private RemoteMix.Bus bound;
        private WasapiRemoteStream.Mixer mixer;

        @Override
        public String open(String name) {
            CrashSentinel s = sentinel;
            boolean reopen = everOpened;
            WasapiRemoteStream st = null;
            try {
                st = new WasapiRemoteStream(api.get());
                stream = st;
                String forced;
                try { forced = forcedDevice.get(); } catch (Throwable t) { forced = null; }
                st.forceDevice(forced);
                if (s != null) s.beforeInit();
                int block;
                try { block = blockFrames.getAsInt(); } catch (Throwable t) { block = WasapiRemoteStream.DEFAULT_REQUEST_FRAMES; }
                String opened = st.open(name, !plainShared, block);
                active = WASAPI_LABEL;
                everOpened = true;
                inUseRetries = 0;
                if (TestConfig.ACTIVE) {
                    WasapiRemoteStream.Stats ss = st.stats();
                    TestHooks.outputBackend(WASAPI_LABEL, ss == null ? "shared"
                                    : backendMode(ss.mode().label(), ss.periodFrames(), ss.bufferFrames(), st.bluetooth()),
                            "padding ahead + max(stream latency, device period)");
                    if (ss != null) TestHooks.outputQueue(ss.describe());
                }
                return opened;
            } catch (Throwable t) {
                if (st != null) st.close();   // open() 自己失败时已经释放过；close 幂等
                stream = null;
                if (s != null) s.disarm();
                int hr = t instanceof WasapiRemoteStream.OpenFailed f ? f.hr() : 0;
                if (hr == WasapiIds.AUDCLNT_E_DEVICE_IN_USE && inUseRetries < MAX_IN_USE_RETRIES) {
                    // 多半是吉他引擎独占着这个设备（OpenAL 在同一个设备上也会失败、然后长退避）：每秒再试，它一放开就跟上
                    if (inUseRetries++ == 0)
                        LOG.info("Remote player audio: output device is in use (likely held exclusively by the guitar output); "
                                + "retrying WASAPI every second");
                    throw new RemoteMixOutput.RetrySoonException(String.valueOf(t.getMessage()));
                }
                if (hr == WasapiIds.AUDCLNT_E_DEVICE_IN_USE) inUseRetries = 0;   // 这一轮用完了；下一次被占用重新给 30 次
                if (reopen && WasapiRemoteStream.transientFailure(hr)) {
                    // 重开时设备暂时不在 / 被占用：这一次先用 OpenAL，下次重开再试 WASAPI（不粘住）
                    LOG.info("Remote player audio: WASAPI reopen failed ({}); using OpenAL until the next reopen", t.getMessage());
                } else {
                    stickyFallback(String.valueOf(t.getMessage()));
                }
                delegate = openal.get();
                String opened = delegate.open(name);
                active = OPENAL_LABEL;
                return opened;
            }
        }

        private boolean healthy;

        @Override
        public boolean pump(RemoteMix.Bus bus) {
            if (delegate != null) return delegate.pump(bus);
            if (bound != bus) {   // 只在第一次（或换了总线）创建：热路径不分配
                bound = bus;
                WasapiRemoteStream st = stream;
                mixer = (out, n) -> {   // 只在绑定时建一次：先把这一块的真实提前量交给总线（节拍器对齐时记下）
                    bus.setBlockLeadMicros(st.leadMicros());
                    bus.mix(out, n);
                };
                if (TestConfig.ACTIVE) stream.hook(new WasapiRemoteStream.Hook() {
                    @Override public void beforeMix(long aheadMicros) { TestHooks.beginMixBlock(bus, aheadMicros); }
                    @Override public void stats(String d) { TestHooks.outputQueue(d); }
                });
            }
            int r = stream.pump(mixer);
            if (r == WasapiIds.S_OK) {
                if (!healthy && stream.wakes() >= HEALTHY_WAKES) {   // 跑顺了：之前的坏重开清零
                    healthy = true;
                    badReopens = 0;
                }
                return true;
            }
            switch (r) {
                case WasapiRemoteStream.REOPEN_DEFAULT_CHANGED ->
                        LOG.info("Remote player audio: the default output device changed; reopening WASAPI output");
                case WasapiRemoteStream.REOPEN_DEEPER -> {
                    plainShared = true;
                    WasapiRemoteStream.Stats st = stream.stats();
                    LOG.info("Remote player audio: WASAPI shared-low kept starving at its full buffer ({}); reopening in plain shared mode",
                            st == null ? "?" : st.describe());
                }
                case WasapiRemoteStream.REOPEN_STALLED -> LOG.warn("Remote player audio: WASAPI output stopped asking for data; reopening");
                default -> LOG.warn("Remote player audio: WASAPI output {}: {}; reopening",
                        WasapiIds.deviceGone(r) ? "disconnected" : "failed", WasapiIds.name(r));
            }
            boolean bad = r == WasapiRemoteStream.REOPEN_STALLED || (r < 0 && stream.wakes() == 0);
            if (bad && !healthy && ++badReopens >= MAX_BAD_REOPENS) stickyFallback("stalled");
            return false;
        }

        @Override
        public boolean blocking() { return delegate == null; }

        @Override
        public void close() {
            if (delegate != null) {
                delegate.close();
                delegate = null;
            }
            if (stream != null) {
                stream.close();
                stream = null;
                CrashSentinel s = sentinel;
                if (s != null) s.disarm();
            }
            active = "";
        }

        /** 测试用。 */
        WasapiRemoteStream stream() { return stream; }
    }
}
