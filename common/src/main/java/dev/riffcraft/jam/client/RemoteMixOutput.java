package dev.riffcraft.jam.client;

import org.lwjgl.openal.AL;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALCCapabilities;
import org.lwjgl.openal.ALCapabilities;
import org.lwjgl.openal.EXTDisconnect;
import org.lwjgl.openal.EXTThreadLocalContext;
import org.lwjgl.openal.SOFTDirectChannels;
import org.lwjgl.openal.SOFTHRTF;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ShortBuffer;
import java.util.concurrent.locks.LockSupport;

import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.ALC10.*;

/**
 * 远程混音的输出线程（RiffCraft-JamOut）：独立于本地音频引擎，没开声卡、没在弹也能听到别人。
 * <p>用 Minecraft 自带的 OpenAL Soft 另开一个播放设备（默认跟随游戏的"设备"选项，失败退回系统默认），
 * 上下文是线程局部的（ALC_EXT_thread_local_context），不碰游戏自己的当前上下文，也不受游戏重载声音系统影响。
 * 每 10 ms 一块（{@link RemoteMix#BLOCK_FRAMES}），最多排 4 块（≈40 ms）；欠载自动重启播放。
 * 循环里零分配：缓冲 id 用 int 数组，PCM 用预分配的堆外 ShortBuffer。
 */
public final class RemoteMixOutput {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    private static final int SR = 48000;
    private static final int FRAMES = RemoteMix.BLOCK_FRAMES;
    private static final int NUM_BUFFERS = 4;
    private static final long BASE_RETRY_NANOS = 5_000_000_000L, MAX_RETRY_NANOS = 60_000_000_000L;
    /** 设备断开（不算失败）后重开前的等待。 */
    private static final long REOPEN_NANOS = 1_000_000_000L;

    private final RemoteMix.Bus bus;
    private volatile Thread thread;
    private volatile String deviceName = "";
    /** 设备选项变了：播放中也会关掉当前设备、清零退避、立刻用新设备重开。读的一方用 getAndSet 消费。 */
    private final java.util.concurrent.atomic.AtomicBoolean deviceChanged = new java.util.concurrent.atomic.AtomicBoolean();
    /** 不可恢复的错误（缺 ALC_EXT_thread_local_context）后不再重试，直到换设备或下次登录（{@link #resetForSession}）。 */
    private volatile boolean gaveUp;
    private final OutputStatus status = new OutputStatus();

    /** 当前状态（OK / RETRYING / GAVE_UP + 原因），任意线程可读。 */
    public OutputStatus status() { return status; }

    /** 登录时调：上一会话的"放弃"不带进新会话。 */
    public synchronized void resetForSession() {
        gaveUp = false;
        status.reset();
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

    public RemoteMixOutput(RemoteMix.Bus bus) { this.bus = bus; }

    public boolean running() { return thread != null; }

    /**
     * 启动（幂等，可每 tick 调）。device 为空 = 系统默认设备。设备在输出线程里打开，不卡调用者。
     * device 和上次不同：清零退避并立刻重试（之前放弃了也会重新开始）。
     */
    public synchronized void start(String device) {
        String d = device == null ? "" : device;
        if (!d.equals(deviceName)) {
            deviceName = d;
            deviceChanged.set(true);
            gaveUp = false;
            status.reset();
            Thread t = thread;
            if (t != null) LockSupport.unpark(t);
        }
        if (thread != null) return;
        if (gaveUp) return;
        Thread t = new Thread(this::run, "RiffCraft-JamOut");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY + 2);
        thread = t;
        t.start();
    }

    public synchronized void stop() {
        Thread t = thread;
        thread = null;
        if (t != null) {
            LockSupport.unpark(t);
            try { t.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        status.stopped();
    }

    private boolean alive(Thread me) { return thread == me; }

    private void run() {
        Thread me = Thread.currentThread();
        int failures = 0;
        boolean warned = false;
        while (alive(me)) {
            long wait;
            try {
                playUntilStoppedOrDisconnected(me);
                failures = 0;          // 正常结束或设备断开：很快重开
                wait = REOPEN_NANOS;
            } catch (FatalOutputException e) {
                LOG.warn("Remote player audio unavailable ({}); other players will not be heard", e.getMessage());
                gaveUp = true;
                status.gaveUp(e.getMessage());
                if (thread == me) thread = null;   // 不拿锁：stop() 可能正拿着锁在 join 我们
                return;
            } catch (Throwable t) {
                failures++;
                wait = backoffNanos(failures);
                status.failed(String.valueOf(t.getMessage()));
                if (!warned) {
                    warned = true;
                    LOG.warn("Remote player audio output failed; retrying with backoff", t);
                } else {
                    LOG.debug("Remote player audio output failed again (attempt {}); next try in {} s", failures, wait / 1_000_000_000L, t);
                }
            }
            long until = System.nanoTime() + wait;
            while (alive(me) && !deviceChanged.get() && System.nanoTime() < until) LockSupport.parkNanos(100_000_000L);
            if (deviceChanged.getAndSet(false)) { failures = 0; warned = false; }   // 读到再清：换设备不会丢
        }
    }

    private void playUntilStoppedOrDisconnected(Thread me) {
        long dev = 0, ctx = 0;
        int source = 0;
        int[] buffers = new int[NUM_BUFFERS];
        int[] free = new int[NUM_BUFFERS];
        int freeCount = 0;
        ShortBuffer pcm = null;
        boolean ctxSet = false;
        try {
            String name = deviceName;
            dev = name.isEmpty() ? 0 : alcOpenDevice(name);
            if (dev == 0) {
                if (!name.isEmpty()) LOG.warn("Remote player audio: device '{}' failed, using default", name);
                dev = alcOpenDevice((CharSequence) null);
                name = "";
            }
            if (dev == 0) throw new IllegalStateException("OpenAL output open failed");
            ALCCapabilities alcCaps = ALC.createCapabilities(dev);
            if (!alcCaps.ALC_EXT_thread_local_context) throw new FatalOutputException("ALC_EXT_thread_local_context not supported");
            boolean disconnectExt = alcCaps.ALC_EXT_disconnect;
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
            if (caps.AL_SOFT_direct_channels) alSourcei(source, SOFTDirectChannels.AL_DIRECT_CHANNELS_SOFT, AL_TRUE);   // 立体声原样送到左右声道
            alGenBuffers(buffers);
            System.arraycopy(buffers, 0, free, 0, NUM_BUFFERS);
            freeCount = NUM_BUFFERS;
            pcm = MemoryUtil.memAllocShort(FRAMES * 2);
            float[] mix = new float[FRAMES * 2];
            LOG.info("Remote player audio output open: '{}'", name.isEmpty() ? "default" : name);

            int loops = 0;
            status.opened();
            while (alive(me) && !deviceChanged.get()) {   // 换设备：正常返回，外层立刻用新设备重开
                int processed = alGetSourcei(source, AL_BUFFERS_PROCESSED);
                for (int i = 0; i < processed && freeCount < NUM_BUFFERS; i++) free[freeCount++] = alSourceUnqueueBuffers(source);
                int queued = alGetSourcei(source, AL_BUFFERS_QUEUED);
                while (freeCount > 0 && queued < NUM_BUFFERS) {
                    bus.mix(mix, FRAMES);
                    for (int i = 0; i < FRAMES * 2; i++) pcm.put(i, (short) Math.round(mix[i] * 32767f));
                    int b = free[--freeCount];
                    alBufferData(b, AL_FORMAT_STEREO16, pcm, SR);
                    alSourceQueueBuffers(source, b);
                    queued++;
                }
                if (queued >= 2 && alGetSourcei(source, AL_SOURCE_STATE) != AL_PLAYING) alSourcePlay(source);   // 首次或欠载后
                if (disconnectExt && (++loops % 500) == 0 && alcGetInteger(dev, EXTDisconnect.ALC_CONNECTED) == 0) {
                    LOG.warn("Remote player audio device disconnected; reopening");
                    return;
                }
                LockSupport.parkNanos(2_000_000L);
            }
        } finally {
            if (ctxSet) {
                if (source != 0) {
                    alSourceStop(source);
                    alSourcei(source, AL_BUFFER, 0);
                    alDeleteSources(source);
                }
                if (buffers[0] != 0) alDeleteBuffers(buffers);
                EXTThreadLocalContext.alcSetThreadContext(0);
                AL.setCurrentThread(null);
            }
            if (ctx != 0) alcDestroyContext(ctx);
            if (dev != 0) alcCloseDevice(dev);
            if (pcm != null) MemoryUtil.memFree(pcm);
        }
    }
}
