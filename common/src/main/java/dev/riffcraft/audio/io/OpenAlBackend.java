package dev.riffcraft.audio.io;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.lwjgl.openal.*;
import org.lwjgl.system.MemoryUtil;

import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.ALC10.*;
import static org.lwjgl.openal.ALC11.*;

/**
 * 基于 Minecraft 自带 OpenAL Soft 的低延迟后端：采集设备 + 独立播放设备。
 * 播放用线程局部上下文（ALC_EXT_thread_local_context），不改动 Minecraft 自己的当前上下文。
 * 所有方法必须在同一个音频线程里调用。
 */
public final class OpenAlBackend implements AudioBackend {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    private static final int SR = 48000;
    private static final long READ_TIMEOUT_NS = 200_000_000L;

    /** 按设备真实的混音周期算出来（打开播放设备后），见 {@link OutputQueuePolicy#forDevice}。 */
    private OutputQueueControl queue;
    private int updateFrames;
    private final Declick declick = new Declick(SR);

    private long capDev, playDev, ctx;
    private ALCapabilities alCaps;
    private String openedInput = "";
    private int source;
    private final ArrayDeque<Integer> freeBuffers = new ArrayDeque<>();
    private int blockFrames, inChannels;
    private ShortBuffer capBuf, outBuf;
    private short[] capArr, outArr;
    private boolean deviceClock, disconnectExt;
    private long blocks;
    /** 诊断用：自打开/恢复以来读到的块数、起点时间、是否是从暂存恢复的、上次是否卡住。 */
    private long blocksRead, startNs;
    private boolean resumed, stalled;
    private String warning = "", outputWarning = "", requestedInput = "";
    /** 设定的输入设备没找到/打不开，改用了默认输入。 */
    private boolean inputFallback;
    /** 暂停时不停采集（引擎对恢复后采集会卡住的设备打开，见 {@link AudioBackend#keepCaptureWhilePaused}）。 */
    private boolean keepCapture, captureStopped;

    public static List<String> listInputDevices() {
        return ALUtil.getStringList(0, ALC_CAPTURE_DEVICE_SPECIFIER);
    }

    public static List<String> listOutputDevices() {
        boolean all = alcIsExtensionPresent(0, "ALC_ENUMERATE_ALL_EXT");
        return ALUtil.getStringList(0, all ? EnumerateAllExt.ALC_ALL_DEVICES_SPECIFIER : ALC_DEVICE_SPECIFIER);
    }

    @Override
    public void open(String inputDevice, String outputDevice, int blockFrames) {
        this.blockFrames = blockFrames;
        openCapture(inputDevice);
        openPlayback(outputDevice);
    }

    private void openCapture(String name) {
        requestedInput = name;
        inputFallback = false;
        List<String> devices;
        try { devices = listInputDevices(); } catch (Throwable t) { devices = List.of(); }
        LOG.info("OpenAL capture devices: {}", devices);
        // 设定里的名字可能来自别的后端/别的电脑（例如 "JAM BUDDY II"），按 DeviceNames 的规则对上 OpenAL 的名字
        String resolved = DeviceNames.resolve(name, devices);
        if (resolved == null) {
            inputFallback = true;
            warning = "gui.riffcraft.input_fallback|" + name + "|" + "default";
            LOG.warn("OpenAL capture device '{}' not in device list, using default", name);
            resolved = "";
        } else if (!resolved.equals(name)) {
            LOG.info("Input '{}' matched OpenAL capture device '{}'", name, resolved);
        }
        if (!tryCapture(resolved) && !resolved.isEmpty()) {
            inputFallback = true;
            warning = "gui.riffcraft.input_fallback|" + name + "|" + "default";
            LOG.warn("OpenAL capture device '{}' failed in every format, falling back to default", resolved);
            tryCapture("");
        }
        if (capDev == 0) throw new IllegalStateException("OpenAL could not open any capture device (Windows: Settings > Privacy > Microphone must allow desktop apps)");
        capArr = new short[blockFrames * inChannels];
        capBuf = MemoryUtil.memAllocShort(blockFrames * inChannels);
        alcCaptureStart(capDev);
        startNs = System.nanoTime();
    }

    /** 按 CaptureFormats 的顺序逐个格式尝试；成功时设好 capDev/inChannels。 */
    private boolean tryCapture(String name) {
        String n = name.isEmpty() ? null : name;
        int cap = blockFrames * 8;
        for (CaptureFormats.Format f : CaptureFormats.ATTEMPTS) {
            long d = alcCaptureOpenDevice(n, SR, f.alFormat(), cap);
            int err = alcGetError(0L);   // 失败时错误记在"空设备"上，读一下顺便清掉
            if (d != 0) {
                capDev = d;
                inChannels = f.channels();
                openedInput = name;
                LOG.info("OpenAL capture opened '{}' as {} ({} ch, {} Hz)", n == null ? "default" : n, f.label(), f.channels(), SR);
                return true;
            }
            LOG.info("OpenAL capture '{}' {} failed (ALC error 0x{})", n == null ? "default" : n, f.label(), Integer.toHexString(err));
        }
        return false;
    }

    private void openPlayback(String name) {
        playDev = name.isEmpty() ? 0 : alcOpenDevice(name);
        if (playDev == 0) {
            if (!name.isEmpty()) {
                warning = outputWarning = "gui.riffcraft.output_fallback|" + name + "|" + "default";
                LOG.warn("OpenAL output device '{}' failed, falling back to default", name);
            }
            playDev = alcOpenDevice((CharSequence) null);
        }
        if (playDev == 0) throw new IllegalStateException("OpenAL output open failed");
        ALCCapabilities alcCaps = ALC.createCapabilities(playDev);
        if (!alcCaps.ALC_EXT_thread_local_context) throw new IllegalStateException("ALC_EXT_thread_local_context not supported");
        deviceClock = alcCaps.ALC_SOFT_device_clock;
        disconnectExt = alcCaps.ALC_EXT_disconnect;

        // 请求小周期：OpenAL Soft 的混音周期 = 采样率 / 刷新率。设备不一定照办（Windows 的 WASAPI 通常是 10 ms 或更长），
        // 所以建好之后查实际值，队列按实际值定
        int requestedRefresh = Math.max(1, SR / blockFrames);
        ctx = alcCreateContext(playDev, new int[]{ALC_FREQUENCY, SR, ALC_REFRESH, requestedRefresh, 0});
        if (ctx == 0) throw new IllegalStateException("OpenAL context creation failed");
        EXTThreadLocalContext.alcSetThreadContext(ctx);
        alCaps = AL.createCapabilities(alcCaps);  // 线程上下文已设置 → 只设为本线程的能力
        AL.setCurrentThread(alCaps);

        int freq = alcGetInteger(playDev, ALC_FREQUENCY);
        int refresh = alcGetInteger(playDev, ALC_REFRESH);
        alcGetError(playDev);
        updateFrames = OutputQueuePolicy.updateFrames(SR, refresh, blockFrames);   // 折成我们 48 kHz 的帧（设备频率可能不同）
        OutputQueuePolicy policy = OutputQueuePolicy.forDevice(updateFrames, blockFrames);
        queue = new OutputQueueControl(policy, SR / blockFrames);
        LOG.info("OpenAL output mix: requested refresh={} Hz ({} frames), actual frequency={} Hz refresh={} Hz -> update={} frames at 48 kHz ({} ms); "
                        + "block={} frames, queue target={} blocks, drop at {} blocks, may grow to {}; buffers={}{}",
                requestedRefresh, blockFrames, freq, refresh, updateFrames,
                String.format(java.util.Locale.ROOT, "%.1f", LatencyEstimate.framesToMs(updateFrames, SR)),
                blockFrames, policy.targetBlocks(), policy.maxBlocks(), policy.grownCeiling(), policy.buffersNeeded(),
                deviceExtras(alcCaps));

        source = alGenSources();
        alSourcef(source, AL_GAIN, 1f);
        alSourcei(source, AL_SOURCE_RELATIVE, AL_TRUE);
        int[] ids = new int[policy.buffersNeeded()];   // 打开时一次分配够，实时路径上不再分配
        alGenBuffers(ids);
        for (int id : ids) freeBuffers.add(id);
        outArr = new short[blockFrames * 2];
        outBuf = MemoryUtil.memAllocShort(blockFrames * 2);
        checkAl("open");
    }

    /** 设备时钟延迟、输出模式（有扩展才查），只用于那一行 INFO 日志。 */
    private String deviceExtras(ALCCapabilities caps) {
        StringBuilder sb = new StringBuilder();
        try {
            if (caps.ALC_SOFT_device_clock) {
                long ns = SOFTDeviceClock.alcGetInteger64vSOFT(playDev, SOFTDeviceClock.ALC_DEVICE_LATENCY_SOFT);
                sb.append(String.format(java.util.Locale.ROOT, ", device latency=%.1f ms", ns / 1e6));
            }
            if (caps.ALC_SOFT_output_mode) {
                sb.append(", output mode=0x").append(Integer.toHexString(alcGetInteger(playDev, SOFTOutputMode.ALC_OUTPUT_MODE_SOFT)));
            }
        } catch (Throwable t) {
            sb.append(", extras query failed: ").append(t);
        }
        alcGetError(playDev);
        return sb.toString();
    }

    @Override
    public boolean readBlock(int channel, float gain, float[] out) {
        long deadline = System.nanoTime() + READ_TIMEOUT_NS;
        while (alcGetInteger(capDev, ALC_CAPTURE_SAMPLES) < blockFrames) {
            if (System.nanoTime() > deadline) {
                warning = "gui.riffcraft.device_disconnected";
                // 超时先查一下设备还在不在（平时每 100 块才查一次）：真被拔掉了就报断开，不当卡住去重开（会悄悄开到默认麦克风）
                boolean capGone = disconnectExt && alcGetInteger(capDev, EXTDisconnect.ALC_CONNECTED) == 0;
                boolean playGone = disconnectExt && alcGetInteger(playDev, EXTDisconnect.ALC_CONNECTED) == 0;
                stalled = !capGone && !playGone;
                if (stalled) {
                    LOG.warn(CaptureStallPolicy.describe(openedInput.isEmpty() ? "default" : openedInput,
                            alcGetInteger(capDev, ALC_CAPTURE_SAMPLES), blocksRead, resumed, (System.nanoTime() - startNs) / 1_000_000));
                } else {
                    LOG.warn("OpenAL {} device disconnected (read timed out)", capGone ? "capture" : "playback");
                }
                return false;
            }
            LockSupport.parkNanos(200_000);
        }
        capBuf.clear();
        alcCaptureSamples(capDev, capBuf, blockFrames);
        blocksRead++;
        capBuf.get(0, capArr);
        PcmCodec.extractChannel(capArr, inChannels, Math.min(channel, inChannels - 1), gain, out, blockFrames);

        if (disconnectExt && (++blocks % 100) == 0) {
            if (alcGetInteger(capDev, EXTDisconnect.ALC_CONNECTED) == 0) { warning = "gui.riffcraft.device_disconnected"; return false; }
            if (alcGetInteger(playDev, EXTDisconnect.ALC_CONNECTED) == 0) { warning = "gui.riffcraft.device_disconnected"; return false; }
        }
        return true;
    }

    @Override
    public void writeBlock(float[] mono, float gainL, float gainR) {
        unqueueProcessed();
        int state = alGetSourcei(source, AL_SOURCE_STATE);
        boolean underran = state == AL_STOPPED;
        if (underran) {
            // 排队的块全播完、声源停了（断流成了静音）。停着的声源上排的块会被当成"已处理"，
            // 所以先全部取回再 rewind 回初始状态，接下来攒目标块数时它们才留在队列里
            unqueueProcessed();
            alSourceRewind(source);
        }
        int queued = alGetSourcei(source, AL_BUFFERS_QUEUED);
        OutputQueueControl.Action action = queue.onBlock(state == AL_PLAYING, underran, queued, !freeBuffers.isEmpty());
        if (action == OutputQueueControl.Action.DROP) {   // 真积压（时钟漂移等）：丢掉这一块，延迟不累积
            declick.drop(mono, 0, blockFrames);   // 下一块和被丢那块的开头交叉淡化，不硬切
            return;
        }
        // 新一轮（第一次启动，或断流后）的第一块从 0 淡入
        if (queue.fadeIn()) declick.gap();
        declick.clean(mono, blockFrames);

        PcmCodec.toStereo16(mono, gainL, gainR, outArr, blockFrames);
        outBuf.clear();
        outBuf.put(0, outArr);
        int buf = freeBuffers.poll();
        alBufferData(buf, AL_FORMAT_STEREO16, outBuf, SR);
        alSourceQueueBuffers(source, buf);

        if (action == OutputQueueControl.Action.QUEUE_AND_PLAY) alSourcePlay(source);  // 攒够目标块数：首次启动或断流后恢复
    }

    private void unqueueProcessed() {
        int processed = alGetSourcei(source, AL_BUFFERS_PROCESSED);
        for (int i = 0; i < processed; i++) freeBuffers.add(alSourceUnqueueBuffers(source));
    }

    @Override
    public String outputStats() {
        OutputQueueControl q = queue;
        return q == null ? "" : "outDrops=" + q.drops() + " outRestarts=" + q.restarts() + " outTarget=" + q.policy().targetBlocks()
                + " update=" + updateFrames;
    }

    /** 自打开以来的丢块数、断流重启数（探测/测试用）。 */
    public long outputDrops() { return queue == null ? 0 : queue.drops(); }
    public long outputRestarts() { return queue == null ? 0 : queue.restarts(); }
    public int updateFrames() { return updateFrames; }

    @Override
    public LatencyEstimate latency() {
        if (capDev == 0 || playDev == 0) return LatencyEstimate.UNKNOWN;
        double in = LatencyEstimate.framesToMs(alcGetInteger(capDev, ALC_CAPTURE_SAMPLES), SR);
        double block = LatencyEstimate.framesToMs(blockFrames, SR);
        // 排队的部分：实际排队的块数，但不少于目标（目标是稳态下平均排着的量；刚混完音时实际数会低一截）
        int queuedBlocks = Math.max(alGetSourcei(source, AL_BUFFERS_QUEUED), queue.policy().targetBlocks());
        double queueMs = queuedBlocks * block;
        double device = deviceClock
                ? SOFTDeviceClock.alcGetInteger64vSOFT(playDev, SOFTDeviceClock.ALC_DEVICE_LATENCY_SOFT) / 1e6
                : 2 * LatencyEstimate.framesToMs(updateFrames, SR);
        return new LatencyEstimate(in, block, queueMs, device);
    }

    @Override
    public boolean reopenCapture() {
        // 只关/开采集设备：播放设备、上下文、声源和输出队列（含长出来的目标）都不动
        if (capDev != 0) { alcCaptureStop(capDev); alcCaptureCloseDevice(capDev); capDev = 0; }
        if (capBuf != null) { MemoryUtil.memFree(capBuf); capBuf = null; }
        warning = outputWarning;
        try {
            openCapture(requestedInput);
        } catch (IllegalStateException e) {
            // 一个采集设备都打不开（capDev == 0）：返回 false，引擎整套 close() 再重开（那条路会正常报错）
            LOG.warn("OpenAL capture reopen found no capture device; asking for a full reopen: {}", e.getMessage());
            return false;
        }
        blocks = 0;
        blocksRead = 0;
        resumed = false;
        stalled = false;
        return true;
    }

    @Override
    public void keepCaptureWhilePaused(boolean keep) { keepCapture = keep; }

    @Override
    public boolean inputFellBack() { return inputFallback; }

    @Override
    public boolean pause() {
        if (capDev == 0 || ctx == 0) return false;
        captureStopped = !keepCapture;
        if (captureStopped) alcCaptureStop(capDev);   // keepCapture：这台设备停了再开采集会卡住，就一直开着，恢复时丢掉攒下的数据
        alSourceStop(source);
        int queued = alGetSourcei(source, AL_BUFFERS_QUEUED);   // 停止后全部变成"已处理"，可以取回
        for (int i = 0; i < queued; i++) freeBuffers.add(alSourceUnqueueBuffers(source));
        alSourceRewind(source);   // 回到初始状态：恢复后第一次写不算"断流"
        EXTThreadLocalContext.alcSetThreadContext(0);
        AL.setCurrentThread(null);
        return true;
    }

    @Override
    public void resume() {
        EXTThreadLocalContext.alcSetThreadContext(ctx);   // 线程局部上下文：新音频线程要重新设一次
        AL.setCurrentThread(alCaps);
        if (disconnectExt && (alcGetInteger(capDev, EXTDisconnect.ALC_CONNECTED) == 0
                || alcGetInteger(playDev, EXTDisconnect.ALC_CONNECTED) == 0)) {
            throw new IllegalStateException("kept OpenAL device was disconnected");
        }
        // 丢掉暂停前残留（采集没停时：暂停期间攒下）在采集缓冲里的旧数据，否则一开始就多出几十毫秒延迟
        int left = alcGetInteger(capDev, ALC_CAPTURE_SAMPLES);
        while (left > 0) {
            int k = Math.min(left, blockFrames);
            capBuf.clear();
            alcCaptureSamples(capDev, capBuf, k);
            left -= k;
        }
        if (captureStopped) alcCaptureStart(capDev);
        captureStopped = false;
        blocks = 0;
        blocksRead = 0;
        startNs = System.nanoTime();
        resumed = true;
        stalled = false;
        checkAl("resume");
    }

    @Override public String openedInput() { return openedInput; }
    @Override public String name() { return "OpenAL"; }
    @Override public String warning() { return warning; }
    @Override public boolean stalled() { return stalled; }

    private static void checkAl(String where) {
        int err = alGetError();
        if (err != AL_NO_ERROR) throw new IllegalStateException("OpenAL error 0x" + Integer.toHexString(err) + " at " + where);
    }

    @Override
    public void close() {
        if (ctx != 0) {
            // 暂停后可能在另一个线程关闭：先把上下文设到当前线程
            EXTThreadLocalContext.alcSetThreadContext(ctx);
            if (alCaps != null) AL.setCurrentThread(alCaps);
            if (source != 0) {
                alSourceStop(source);
                int queued = alGetSourcei(source, AL_BUFFERS_QUEUED);
                for (int i = 0; i < queued; i++) freeBuffers.add(alSourceUnqueueBuffers(source));
                alDeleteSources(source);
                source = 0;
            }
            for (int b : freeBuffers) alDeleteBuffers(b);
            freeBuffers.clear();
            EXTThreadLocalContext.alcSetThreadContext(0);
            AL.setCurrentThread(null);
            alcDestroyContext(ctx);
            ctx = 0;
        }
        if (playDev != 0) { alcCloseDevice(playDev); playDev = 0; }
        if (capDev != 0) { alcCaptureStop(capDev); alcCaptureCloseDevice(capDev); capDev = 0; }
        if (capBuf != null) { MemoryUtil.memFree(capBuf); capBuf = null; }
        if (outBuf != null) { MemoryUtil.memFree(outBuf); outBuf = null; }
    }
}
