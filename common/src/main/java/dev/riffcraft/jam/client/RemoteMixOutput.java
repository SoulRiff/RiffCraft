package dev.riffcraft.jam.client;

import dev.riffcraft.audio.io.OpenAlBackend;
import dev.riffcraft.audio.io.OutputQueuePolicy;
import dev.riffcraft.audio.io.wasapi.NativeWasapiApi;
import dev.riffcraft.audio.io.wasapi.WasapiBackend;
import dev.riffcraft.test.TestConfig;
import dev.riffcraft.test.TestHooks;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALCCapabilities;
import org.lwjgl.openal.ALCapabilities;
import org.lwjgl.openal.EXTDisconnect;
import org.lwjgl.openal.EXTThreadLocalContext;
import org.lwjgl.openal.SOFTDirectChannels;
import org.lwjgl.openal.SOFTHRTF;
import org.lwjgl.openal.SOFTSourceLatency;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ShortBuffer;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.ALC10.*;

/**
 * 远程混音的输出线程（RiffCraft-JamOut）：独立于本地音频引擎，没开声卡、没在弹也能听到别人。
 * <p>用 Minecraft 自带的 OpenAL Soft 另开一个播放设备（默认跟随游戏的"设备"选项，失败退回系统默认），
 * 上下文是线程局部的（ALC_EXT_thread_local_context），不碰游戏自己的当前上下文，也不受游戏重载声音系统影响。
 * 每 10 ms 一块（{@link RemoteMix#BLOCK_FRAMES}），排多少块按设备真实的混音周期定（{@link RemoteQueueSizer}：
 * ≈ 一个周期 + 一块，从实际取走的帧数里学，只往大了学），不再写死 4 块；欠载时目标加一块，攒够目标再重新播放。
 * 循环里零分配：缓冲 id 用 int 数组，PCM 用预分配的堆外 ShortBuffer。
 * <p>生命周期（打开/重开/退避/放弃）与设备操作分开：设备是 {@link Device}，测试里用假的。
 * <p>Windows 上走 WASAPI 路径时（与 AudioEngine 同一条件），设备改由 {@link RemoteOutputSelector} 选：WASAPI 共享模式
 * （{@link dev.riffcraft.audio.io.wasapi.WasapiRemoteStream}，事件驱动，绕开 OpenAL Soft 约 50 ms 的设备缓冲），
 * 打不开就回退到下面的 OpenAL 设备并记住（本次游戏）；Mac / Linux 仍然是 OpenAL。
 */
public final class RemoteMixOutput {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    private static final int SR = 48000;
    private static final int FRAMES = RemoteMix.BLOCK_FRAMES;
    private static final int NUM_BUFFERS = RemoteQueueSizer.buffersNeeded(FRAMES);
    private static final long BASE_RETRY_NANOS = 5_000_000_000L, MAX_RETRY_NANOS = 60_000_000_000L;
    /** 设备断开（不算失败）后重开前的等待。 */
    private static final long REOPEN_NANOS = 1_000_000_000L;

    /** 一个打开的输出设备（只在输出线程里用）。 */
    interface Device {
        /** 打开；不可恢复时抛 {@link FatalOutputException}，其他异常按退避重试。返回实际打开的设备名（"" = 默认）。 */
        String open(String name);

        /** 补满队列一次；返回 false = 设备断开。 */
        boolean pump(RemoteMix.Bus bus);

        void close();

        /** pump 自己等设备事件（WASAPI 事件驱动）：循环里不再额外睡 2 ms。 */
        default boolean blocking() { return false; }

        /**
         * 刚渲染的一块从 bus.mix 到出声的估计（微秒）：排在它前面的队列 + 设备自身延迟；未知为 −1。
         * 每次 pump 之后在输出线程里调，必须零分配。
         */
        default long latencyMicros() { return -1; }
    }

    private final RemoteMix.Bus bus;
    private final Supplier<Device> devices;
    private volatile Thread thread;
    /** stop() 等不到它结束的旧线程（比如 Windows 上关设备很慢）：它还活着时不开新线程，免得两个线程同时碰设备。 */
    private volatile Thread retiring;
    private volatile String deviceName = "";
    /** 线程在跑时设备选项变了：播放中也会关掉当前设备、清零退避、立刻用新设备重开。输出线程用 getAndSet 消费。 */
    private final AtomicBoolean deviceChanged = new AtomicBoolean();
    /** 每次设备选项变化加 1（持锁）：输出线程据此判断"放弃"是否针对的还是当前设备。 */
    private int deviceGen;
    /** 不可恢复的错误（缺 ALC_EXT_thread_local_context）后不再重试，直到换设备或下次登录（{@link #resetForSession}）。 */
    private volatile boolean gaveUp;
    private final OutputStatus status = new OutputStatus();
    /** 最近一次 pump 后设备报告的"渲染到出声"延迟（微秒），−1 = 未知 / 没开。录音节拍器补偿用（任意线程可读）。 */
    private volatile long outLatencyMicros = -1;

    /** Windows + WASAPI 路径：WASAPI 共享模式（失败回退 OpenAL）；其他系统：OpenAL Soft。 */
    public RemoteMixOutput(RemoteMix.Bus bus) { this(bus, standardSelector()); }

    /** 与 AudioEngine 走 WASAPI 的条件相同：后端 auto / wasapi，64 位 Windows。 */
    static RemoteOutputSelector standardSelector() {
        RemoteOutputSelector sel = new RemoteOutputSelector(
                () -> dev.riffcraft.audio.AudioEngine.usesWasapi(dev.riffcraft.ClientConfig.BACKEND.get())
                        && dev.riffcraft.audio.io.wasapi.WasapiBackend.platformSupported(),
                dev.riffcraft.audio.io.wasapi.NativeWasapiApi::new,
                () -> dev.riffcraft.platform.Platform.get().configDir().resolve(RemoteOutputSelector.LOCK_FILE),
                OpenAlDevice::new,
                dev.riffcraft.ClientConfig.BUFFER_FRAMES::get);
        sel.forcedDevice(RemoteOutHook::spec);
        return sel;
    }

    RemoteMixOutput(RemoteMix.Bus bus, Supplier<Device> devices) {
        this.bus = bus;
        this.devices = devices;
    }

    /** 打不开设备时的退避：5 s → 10 s → 20 s …，最多 60 s。failures 从 1 开始。 */
    static long backoffNanos(int failures) {
        if (failures <= 1) return BASE_RETRY_NANOS;
        int shift = Math.min(failures - 1, 4);
        return Math.min(MAX_RETRY_NANOS, BASE_RETRY_NANOS << shift);
    }

    /** 不可恢复的输出错误（重试也没用）。 */
    static final class FatalOutputException extends RuntimeException {
        FatalOutputException(String m) { super(m); }
    }

    /** "重试 WASAPI"：清掉远程输出的 WASAPI 回退 / 崩溃禁用；正在播放就立刻重开（用 WASAPI 再试）。 */
    public synchronized void retryWasapi() {
        if (!(devices instanceof RemoteOutputSelector sel)) return;
        sel.retry();
        Thread t = thread;
        if (t != null) {
            deviceChanged.set(true);
            LockSupport.unpark(t);
        }
    }

    /** 主线程每 tick：WASAPI 稳定后删掉崩溃哨兵锁（文件 I/O 不在输出线程上）。 */
    public void tick(long nowNanos) {
        if (devices instanceof RemoteOutputSelector sel) sel.tick(nowNanos);
    }

    /** 远程输出的 WASAPI 回退过 / 被崩溃保护禁用了（K 菜单显示"重试 WASAPI"）。 */
    public boolean wasapiNeedsRetry() { return devices instanceof RemoteOutputSelector sel && sel.needsRetry(); }

    /** 当前状态（OK / RETRYING / GAVE_UP + 原因），任意线程可读。 */
    public OutputStatus status() { return status; }

    public boolean running() { return thread != null; }

    /** 远程输出（节拍器、投影声音）从渲染到出声的延迟估计（微秒）；未知为 −1。 */
    public long outLatencyMicros() { return outLatencyMicros; }

    /** 登录时调：上一会话的"放弃"不带进新会话，也重新允许提示一次。 */
    public synchronized void resetForSession() {
        gaveUp = false;
        status.resetSession();
    }

    /**
     * 启动（幂等，可每 tick 调）。device 为空 = 系统默认设备。设备在输出线程里打开，不卡调用者。
     * device 和上次不同：清掉"放弃"；线程在跑就让它关掉旧设备、立刻开新设备。
     * 新建线程时不会带着旧的"换设备"标记（否则第一次打开会马上关掉重开）。
     */
    public synchronized void start(String device) {
        String d = device == null ? "" : device;
        boolean changed = !d.equals(deviceName);
        if (changed) {
            deviceName = d;
            deviceGen++;
            gaveUp = false;
            status.resetState();
        }
        if (thread != null) {
            if (changed) {
                deviceChanged.set(true);
                LockSupport.unpark(thread);
            }
            return;
        }
        if (gaveUp) return;
        Thread old = retiring;
        if (old != null) {
            if (old.isAlive()) return;   // 每 tick 都会再调，旧线程结束后就能开
            retiring = null;
        }
        deviceChanged.set(false);
        Thread t = new Thread(this::run, "RiffCraft-JamOut");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY + 2);
        thread = t;
        t.start();
    }

    /** 停止并等输出线程收尾（最多 1 s）。不持锁等待，免得和线程的"放弃"提交互相卡住。 */
    public void stop() {
        Thread t;
        synchronized (this) {
            t = thread;
            thread = null;
        }
        if (t != null) {
            LockSupport.unpark(t);
            try { t.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            if (t.isAlive()) retiring = t;
        }
        outLatencyMicros = -1;
        status.stopped();
    }

    private boolean alive(Thread me) { return thread == me; }

    private void run() {
        Thread me = Thread.currentThread();
        int failures = 0;
        boolean warned = false;
        while (alive(me)) {
            long wait;
            int gen;
            synchronized (this) { gen = deviceGen; }
            try {
                playUntilStoppedOrDisconnected(me);
                failures = 0;          // 正常结束、设备断开或换设备：很快重开
                wait = REOPEN_NANOS;
            } catch (FatalOutputException e) {
                synchronized (this) {
                    // 只有设备没换过、也没被 stop/重启替换时才放弃；否则这次失败作废，接着用新设备试
                    if (gen == deviceGen && thread == me) {
                        LOG.warn("Remote player audio unavailable ({}); other players will not be heard", e.getMessage());
                        gaveUp = true;
                        status.gaveUp(e.getMessage());
                        thread = null;
                        return;
                    }
                }
                wait = 0;
            } catch (Throwable t) {
                failures++;
                wait = backoffNanos(failures);
                synchronized (this) { if (thread == me) status.failed(String.valueOf(t.getMessage())); }   // 已被替换的旧线程不改状态
                if (!warned) {
                    warned = true;
                    LOG.warn("Remote player audio output failed; retrying with backoff", t);
                } else {
                    LOG.debug("Remote player audio output failed again (attempt {}); next try in {} s", failures, wait / 1_000_000_000L, t);
                }
            }
            long until = System.nanoTime() + wait;
            while (alive(me) && !deviceChanged.get() && System.nanoTime() < until) LockSupport.parkNanos(100_000_000L);
            boolean changed;
            synchronized (this) { changed = thread == me && deviceChanged.getAndSet(false); }   // 读到再清；旧线程不能偷走新线程的标记
            if (changed) { failures = 0; warned = false; }
        }
    }

    private void playUntilStoppedOrDisconnected(Thread me) {
        Device dev = devices.get();
        try {
            String opened = dev.open(deviceName);
            LOG.info("Remote player audio output open: '{}'", opened.isEmpty() ? "default" : opened);
            if (TestConfig.ACTIVE) TestHooks.outputOpened(opened);
            synchronized (this) { if (thread == me) status.opened(); }
            while (alive(me) && !deviceChanged.get()) {   // 换设备：正常返回，外层立刻用新设备重开
                if (!dev.pump(bus)) {
                    LOG.debug("Remote player audio output closed by the device; reopening");   // 原因由设备自己记
                    return;
                }
                long lat = dev.latencyMicros();
                if (lat != outLatencyMicros && alive(me)) outLatencyMicros = lat;
                if (!dev.blocking()) LockSupport.parkNanos(2_000_000L);
            }
        } finally {
            if (alive(me)) outLatencyMicros = -1;
            dev.close();
        }
    }

    // ---------------- 真实的 OpenAL 设备

    private static final class OpenAlDevice implements Device {
        private long dev, ctx;
        private int source;
        private final int[] buffers = new int[NUM_BUFFERS];
        private final int[] free = new int[NUM_BUFFERS];
        private int freeCount, loops;
        private ShortBuffer pcm;
        private final float[] mix = new float[FRAMES * 2];
        private boolean ctxSet, disconnectExt, sourceLatencyExt;
        private RemoteQueueSizer sizer;
        /** 设备已经播完（取回）的帧数；加上当前块的 AL_SAMPLE_OFFSET 就是播放位置。 */
        private long playedFrames, lastPos;
        private boolean playing;
        private long lastPumpNanos = System.nanoTime();
        /** 最近一次 pump 算出的"渲染到出声"延迟（微秒），−1 = 还没在播。 */
        private long latency = -1;

        @Override public long latencyMicros() { return latency; }

        @Override
        public String open(String name) {
            String forced = RemoteOutHook.spec();
            if (forced != null) name = forcedName(forced, name);
            dev = name.isEmpty() ? 0 : alcOpenDevice(name);
            if (dev == 0) {
                if (!name.isEmpty()) LOG.warn("Remote player audio: device '{}' failed, using default", name);
                dev = alcOpenDevice((CharSequence) null);
                name = "";
            }
            if (dev == 0) throw new IllegalStateException("OpenAL output open failed");
            ALCCapabilities alcCaps = ALC.createCapabilities(dev);
            if (!alcCaps.ALC_EXT_thread_local_context) throw new FatalOutputException("ALC_EXT_thread_local_context not supported");
            disconnectExt = alcCaps.ALC_EXT_disconnect;
            // 关掉 HRTF：我们送的是已经声像好的立体声，HRTF 会给吉他音色上色
            int[] attrs = alcCaps.ALC_SOFT_HRTF
                    ? new int[]{ALC_FREQUENCY, SR, ALC_REFRESH, SR / FRAMES, SOFTHRTF.ALC_HRTF_SOFT, ALC_FALSE, 0}
                    : new int[]{ALC_FREQUENCY, SR, ALC_REFRESH, SR / FRAMES, 0};
            ctx = alcCreateContext(dev, attrs);
            if (ctx == 0) throw new IllegalStateException("OpenAL context creation failed");   // 设备忙/独占模式时可能是暂时的：照常退避重试
            EXTThreadLocalContext.alcSetThreadContext(ctx);
            ctxSet = true;
            ALCapabilities caps = AL.createCapabilities(alcCaps);
            AL.setCurrentThread(caps);

            source = alGenSources();
            alSourcef(source, AL_GAIN, 1f);
            alSourcei(source, AL_SOURCE_RELATIVE, AL_TRUE);
            sourceLatencyExt = caps.AL_SOFT_source_latency;
            if (caps.AL_SOFT_direct_channels) alSourcei(source, SOFTDirectChannels.AL_DIRECT_CHANNELS_SOFT, AL_TRUE);   // 立体声原样送到左右声道
            alGenBuffers(buffers);
            System.arraycopy(buffers, 0, free, 0, NUM_BUFFERS);
            freeCount = NUM_BUFFERS;
            pcm = MemoryUtil.memAllocShort(FRAMES * 2);
            // OpenAL Soft 不一定照我们请求的 ALC_REFRESH 来：查实际值作起点，播放中再从实际取走的帧数里学
            int refresh = alcGetInteger(dev, ALC_REFRESH);
            int freq = alcGetInteger(dev, ALC_FREQUENCY);
            alcGetError(dev);
            sizer = new RemoteQueueSizer(OutputQueuePolicy.updateFrames(SR, refresh, FRAMES), FRAMES, 500);   // 每 2 ms 补一次 → 约 1 秒一窗
            playedFrames = lastPos = 0;
            playing = false;
            LOG.info("Remote player audio output: device frequency={} Hz refresh={} Hz -> queue {}", freq, refresh, sizer.describe());
            if (TestConfig.ACTIVE) {
                TestHooks.outputBackend("OpenAL-Soft", "shared(OpenAL Soft default backend; WASAPI shared on Windows, CoreAudio on macOS)",
                        "queue ahead + AL_SOFT_source_latency");
                TestHooks.outputQueue(sizer.describe());
            }
            return name;
        }

        /** 测试钩子 remoteOut：换成对应的 OpenAL 设备名（找不到就照旧）。 */
        private static String forcedName(String spec, String name) {
            java.util.List<String> wasapi = java.util.List.of();
            if (spec.trim().startsWith("#") && WasapiBackend.platformSupported()) {
                try {
                    wasapi = WasapiBackend.listDevices(new NativeWasapiApi(), false);
                } catch (Throwable t) {
                    LOG.warn("Remote player audio: test hook remoteOut='{}' could not list WASAPI devices: {}", spec, t.toString());
                }
            }
            java.util.List<String> al;
            try { al = OpenAlBackend.listOutputDevices(); } catch (Throwable t) { al = java.util.List.of(); }
            String pick = RemoteOutHook.openAlName(spec, wasapi, al);
            if (pick == null) {
                LOG.warn("Remote player audio: test hook remoteOut='{}' matched no OpenAL device {}; using '{}'", spec, al, name);
                return name;
            }
            LOG.info("Remote player audio: test hook remoteOut='{}' -> OpenAL device '{}'", spec, pick);
            return pick;
        }

        @Override
        public boolean pump(RemoteMix.Bus bus) {
            long nowNanos = System.nanoTime(), gapSince = lastPumpNanos;
            lastPumpNanos = nowNanos;
            int state = alGetSourcei(source, AL_SOURCE_STATE);
            int processed = alGetSourcei(source, AL_BUFFERS_PROCESSED);
            for (int i = 0; i < processed && freeCount < NUM_BUFFERS; i++) free[freeCount++] = alSourceUnqueueBuffers(source);
            playedFrames += (long) processed * FRAMES;
            int queued = alGetSourcei(source, AL_BUFFERS_QUEUED);
            if (playing) {
                if (state != AL_PLAYING) {   // 排的块全播完、声源停了：目标加一块
                    playing = false;
                    sizer.onUnderrun((nowNanos - gapSince) * SR / 1_000_000_000L);
                    if (sizer.underruns() <= 5) LOG.info("Remote player audio output ran dry (gap since last pump {} ms) -> queue {}",
                            (nowNanos - gapSince) / 1_000_000, sizer.describe());   // 罕见事件，不在每块的路径上
                    if (TestConfig.ACTIVE) TestHooks.outputQueue(sizer.describe());
                } else {
                    long pos = playedFrames + (queued > 0 ? alGetSourcei(source, org.lwjgl.openal.AL11.AL_SAMPLE_OFFSET) : 0);
                    if (sizer.onConsumed(pos - lastPos)) {
                        LOG.info("Remote player audio output: learned device period -> queue {}", sizer.describe());
                        if (TestConfig.ACTIVE) TestHooks.outputQueue(sizer.describe());
                    }
                    lastPos = pos;
                }
            }
            int target = sizer.target();
            long aheadMicros = aheadMicros(queued);
            while (freeCount > 0 && queued < target) {
                if (TestConfig.ACTIVE) TestHooks.beginMixBlock(bus, aheadMicros + (long) queued * FRAMES * 1_000_000L / SR);
                bus.mix(mix, FRAMES);
                for (int i = 0; i < FRAMES * 2; i++) pcm.put(i, (short) Math.round(mix[i] * 32767f));
                int b = free[--freeCount];
                alBufferData(b, AL_FORMAT_STEREO16, pcm, SR);
                alSourceQueueBuffers(source, b);
                queued++;
            }
            if (!playing && sizer.readyToPlay(queued)) {   // 首次或欠载后：攒够目标再播
                alSourcePlay(source);
                playing = true;
                lastPos = playedFrames;
            }
            // 稳态下新块渲染时前面排着 queued − 1 块：它到出声 = 设备延迟 − 当前块已播 + (queued − 1) × 10 ms
            latency = playing && queued > 0 ? Math.max(0, aheadMicros(queued) + (long) (queued - 1) * FRAMES * 1_000_000L / SR) : -1;
            if (disconnectExt && (++loops % 500) == 0 && alcGetInteger(dev, EXTDisconnect.ALC_CONNECTED) == 0) {
                LOG.warn("Remote player audio device disconnected; reopening");
                return false;
            }
            return true;
        }

        private final double[] latencyOut = new double[2];

        /**
         * 排在新块前面的播放时间之外的部分 = 设备延迟（AL_SOFT_source_latency 有则用）− 当前块已播放的样本。
         * 再加上 queued × 10 ms 就是新块第一个样本到出声的估计。零分配（LWJGL 用栈上缓冲传数组）。
         */
        private long aheadMicros(int queued) {
            long played = queued > 0 ? alGetSourcei(source, org.lwjgl.openal.AL11.AL_SAMPLE_OFFSET) * 1_000_000L / SR : 0;
            double deviceSec = 0;
            if (sourceLatencyExt) {
                SOFTSourceLatency.alGetSourcedvSOFT(source, SOFTSourceLatency.AL_SEC_OFFSET_LATENCY_SOFT, latencyOut);
                deviceSec = latencyOut[1];
            }
            return (long) (deviceSec * 1e6) - played;
        }

        @Override
        public void close() {
            if (ctxSet) {
                if (source != 0) {
                    alSourceStop(source);
                    alSourcei(source, AL_BUFFER, 0);
                    alDeleteSources(source);
                    source = 0;
                }
                if (buffers[0] != 0) alDeleteBuffers(buffers);
                EXTThreadLocalContext.alcSetThreadContext(0);
                AL.setCurrentThread(null);
                ctxSet = false;
            }
            if (ctx != 0) { alcDestroyContext(ctx); ctx = 0; }
            if (dev != 0) { alcCloseDevice(dev); dev = 0; }
            latency = -1;
            if (pcm != null) { MemoryUtil.memFree(pcm); pcm = null; }
        }
    }
}
