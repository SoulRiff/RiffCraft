package dev.riffcraft.audio.io.coreaudio;

import com.sun.jna.CallbackReference;
import com.sun.jna.CallbackThreadInitializer;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.PointerByReference;
import dev.riffcraft.audio.io.DefaultDeviceWatch;
import dev.riffcraft.audio.io.FloatRing;
import dev.riffcraft.audio.io.JitterGate;
import dev.riffcraft.audio.io.RingTrim;
import dev.riffcraft.audio.io.LatencyEstimate;
import dev.riffcraft.audio.io.RealtimeProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static dev.riffcraft.audio.io.coreaudio.CoreAudioLib.*;

/**
 * macOS 低延迟后端（借鉴库乐队）：输入、输出各一个 AUHAL，I/O 缓冲设为 blockFrames；
 * 输入回调把所选声道放进无锁环形缓冲，输出渲染回调取出后直接在实时线程里跑效果链。
 * 环形缓冲积压超过 2 块就丢弃到 1 块，保证延迟有上限。按输入设备的实际采样率处理，不改系统设置。
 */
public final class CoreAudioBackend implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    private static final int MAX_FRAMES = 4096;

    private CoreAudioDevices.Device inDev, outDev;
    private double sampleRate;
    private int blockFrames, channel, inChannels;
    private volatile int inIo, outIo;
    private Pointer inUnit, outUnit;
    private Memory inAbl;
    private Memory[] inBufs;
    private FloatRing ring;
    private volatile RealtimeProcessor processor;
    private String warning = "";

    // 回调对象必须强引用，否则会被 GC 回收导致崩溃
    private RenderCallback inputCallback, renderCallback;

    // 只在实时线程里使用的预分配缓冲
    private final float[] inTmp = new float[MAX_FRAMES], mono = new float[MAX_FRAMES], side = new float[MAX_FRAMES];
    private final float[] gains = new float[2];
    private final JitterGate jitter = new JitterGate();
    private volatile int underruns, drops, maxInFrames, maxOutFrames;
    private volatile float outPeak;

    public static java.util.List<String> listInputDevices() { return CoreAudioDevices.inputNames(); }
    public static java.util.List<String> listOutputDevices() { return CoreAudioDevices.outputNames(); }

    /** 找设备、创建并配置两个 AUHAL（还不开始播放）。 */
    public void open(String inputDevice, String outputDevice, int blockFrames, int channel) {
        if (!isMac()) throw new IllegalStateException("CoreAudio is macOS only");
        this.blockFrames = blockFrames;
        inDev = CoreAudioDevices.find(inputDevice, true);
        outDev = CoreAudioDevices.find(outputDevice, false);
        // 设定的设备没连上：自动改用系统默认，并告诉玩家实际用的是哪个（"翻译键|参数|参数" 格式，界面里翻译）
        if (!inputDevice.isEmpty() && !inDev.name().equals(inputDevice)) {
            warning = "gui.riffcraft.input_fallback|" + inputDevice + "|" + inDev.name();
        } else if (!outputDevice.isEmpty() && !outDev.name().equals(outputDevice)) {
            warning = "gui.riffcraft.output_fallback|" + outputDevice + "|" + outDev.name();
        }
        if (inDev.inputChannels() <= 0) throw new IllegalStateException("input device has no input channels: " + inDev.name());
        inChannels = Math.min(inDev.inputChannels(), 8);
        this.channel = Math.min(channel, inChannels - 1);
        sampleRate = CoreAudioDevices.sampleRate(inDev.id());
        ring = new FloatRing(MAX_FRAMES * 2);  // 至少能装下两次最大的输入块

        inUnit = newHalUnit();
        Memory one = intMem(1), zero = intMem(0);
        check(AudioToolbox.I.AudioUnitSetProperty(inUnit, PROP_ENABLE_IO, UNIT_SCOPE_INPUT, BUS_INPUT, one, 4), "enable input");
        check(AudioToolbox.I.AudioUnitSetProperty(inUnit, PROP_ENABLE_IO, UNIT_SCOPE_OUTPUT, BUS_OUTPUT, zero, 4), "disable output on input unit");
        check(AudioToolbox.I.AudioUnitSetProperty(inUnit, PROP_CURRENT_DEVICE, UNIT_SCOPE_GLOBAL, 0, intMem(inDev.id()), 4), "set input device");
        setBufferSize(inUnit);
        Memory inFmt = floatFormat(sampleRate, inChannels);
        check(AudioToolbox.I.AudioUnitSetProperty(inUnit, PROP_STREAM_FORMAT, UNIT_SCOPE_OUTPUT, BUS_INPUT, inFmt, 40), "set input format");
        check(AudioToolbox.I.AudioUnitSetProperty(inUnit, PROP_MAX_FRAMES_PER_SLICE, UNIT_SCOPE_GLOBAL, 0, intMem(MAX_FRAMES), 4), "max frames (in)");

        // 自己的 AudioBufferList：每个声道一个缓冲
        inBufs = new Memory[inChannels];
        inAbl = new Memory(8 + 16L * inChannels);
        inAbl.setInt(0, inChannels);
        for (int c = 0; c < inChannels; c++) {
            inBufs[c] = new Memory(MAX_FRAMES * 4L);
            inAbl.setInt(8 + c * 16L, 1);
            inAbl.setInt(12 + c * 16L, MAX_FRAMES * 4);
            inAbl.setPointer(16 + c * 16L, inBufs[c]);
        }
        inputCallback = this::onInput;
        Native.setCallbackThreadInitializer(inputCallback, new CallbackThreadInitializer(true, false, "RiffCraft-CoreAudio-In"));
        check(AudioToolbox.I.AudioUnitSetProperty(inUnit, PROP_SET_INPUT_CALLBACK, UNIT_SCOPE_GLOBAL, 0, callbackStruct(inputCallback), 16), "set input callback");

        outUnit = newHalUnit();
        check(AudioToolbox.I.AudioUnitSetProperty(outUnit, PROP_CURRENT_DEVICE, UNIT_SCOPE_GLOBAL, 0, intMem(outDev.id()), 4), "set output device");
        setBufferSize(outUnit);
        // 客户端格式用输入设备采样率；AUHAL 负责转换到输出设备的采样率
        check(AudioToolbox.I.AudioUnitSetProperty(outUnit, PROP_STREAM_FORMAT, UNIT_SCOPE_INPUT, BUS_OUTPUT, floatFormat(sampleRate, 2), 40), "set output format");
        check(AudioToolbox.I.AudioUnitSetProperty(outUnit, PROP_MAX_FRAMES_PER_SLICE, UNIT_SCOPE_GLOBAL, 0, intMem(MAX_FRAMES), 4), "max frames (out)");
        renderCallback = this::onRender;
        Native.setCallbackThreadInitializer(renderCallback, new CallbackThreadInitializer(true, false, "RiffCraft-CoreAudio-Out"));
        check(AudioToolbox.I.AudioUnitSetProperty(outUnit, PROP_SET_RENDER_CALLBACK, UNIT_SCOPE_INPUT, BUS_OUTPUT, callbackStruct(renderCallback), 16), "set render callback");

        check(AudioToolbox.I.AudioUnitInitialize(inUnit), "initialize input unit");
        check(AudioToolbox.I.AudioUnitInitialize(outUnit), "initialize output unit");
        // 设备不一定接受我们要的缓冲大小：读回实际值，用于积压上限
        inIo = Math.max(1, CoreAudioDevices.getInt(inDev.id(), PROP_BUFFER_FRAME_SIZE, SCOPE_GLOBAL));
        outIo = Math.max(1, CoreAudioDevices.getInt(outDev.id(), PROP_BUFFER_FRAME_SIZE, SCOPE_GLOBAL));
        if (inIo != blockFrames || outIo != blockFrames) {
            LOG.info("CoreAudio: requested {} frames, devices use in={} out={}", blockFrames, inIo, outIo);
        }
    }

    public double sampleRate() { return sampleRate; }

    public String inputName() { return inDev == null ? "" : inDev.name(); }

    public String outputName() { return outDev == null ? "" : outDev.name(); }

    public void start(RealtimeProcessor p) {
        processor = p;
        check(AudioToolbox.I.AudioOutputUnitStart(inUnit), "start input");
        check(AudioToolbox.I.AudioOutputUnitStart(outUnit), "start output");
        LOG.info("CoreAudio started: in='{}' ({} ch, {} Hz) out='{}' block={}", inDev.name(), inChannels, (int) sampleRate, outDev.name(), blockFrames);
    }

    private int onInput(Pointer refCon, Pointer flags, Pointer ts, int bus, int frames, Pointer ioData) {
        try {
            if (frames > MAX_FRAMES) return 0;
            for (int c = 0; c < inChannels; c++) inAbl.setInt(12 + c * 16L, frames * 4);
            int st = AudioToolbox.I.AudioUnitRender(inUnit, flags, ts, BUS_INPUT, frames, inAbl);
            if (st != 0) return st;
            if (frames > maxInFrames) maxInFrames = frames;
            inBufs[channel].read(0, inTmp, 0, frames);
            ring.write(inTmp, frames);
        } catch (Throwable t) {
            // 实时线程里不能抛出
        }
        return 0;
    }

    private int onRender(Pointer refCon, Pointer flags, Pointer ts, int bus, int frames, Pointer ioData) {
        try {
            int nBuf = ioData.getInt(0);
            if (frames > MAX_FRAMES || nBuf < 1) return 0;
            // 积压超过两个 I/O 块：丢到只剩一个，延迟不累积（按输入、输出里较大的 I/O 块计算）
            int drop = RingTrim.framesToDrop(ring.available(), frames, inIo, outIo);
            if (drop > 0) { ring.skip(drop); drops++; }
            if (frames > maxOutFrames) maxOutFrames = frames;
            if (jitter.canRead(ring.available(), frames, inIo)) {
                ring.read(mono, frames);
            } else {
                underruns++;
                java.util.Arrays.fill(mono, 0, frames, 0f);   // 还没攒够：这一块静音，下次从完整数据继续
            }
            RealtimeProcessor p = processor;
            if (p != null) {
                gains[0] = gains[1] = 1f;   // 处理器没设置增益时按 1 处理
                p.process(mono, frames, gains);
            } else gains[0] = gains[1] = 0f;   // 启动/停止的瞬间：输出静音，不能把未处理的原始信号放出去
            for (int b = 0; b < nBuf; b++) {
                Pointer data = ioData.getPointer(16 + b * 16L);
                float g = b == 0 ? gains[0] : gains[1];
                for (int i = 0; i < frames; i++) { side[i] = limit(mono[i] * g); float v = Math.abs(side[i]); if (v > outPeak) outPeak = v; }
                data.write(0, side, 0, frames);
            }
        } catch (Throwable t) {
            // 实时线程里不能抛出
        }
        return 0;
    }

    private static float limit(float x) {
        return dev.riffcraft.audio.io.PcmCodec.softLimit(x);
    }

    public LatencyEstimate latency() {
        if (inDev == null) return LatencyEstimate.UNKNOWN;
        double in = CoreAudioDevices.oneWayLatencyFrames(inDev.id(), SCOPE_INPUT) * 1000.0 / sampleRate;
        double out = CoreAudioDevices.oneWayLatencyFrames(outDev.id(), SCOPE_OUTPUT) * 1000.0 / CoreAudioDevices.sampleRate(outDev.id());
        double ringMs = ring.available() * 1000.0 / sampleRate;
        return new LatencyEstimate(in, 0, ringMs, out);
    }

    /** 设备还在、没被拔掉。 */
    public boolean healthy() {
        boolean ok = CoreAudioDevices.isAlive(inDev.id()) && CoreAudioDevices.isAlive(outDev.id());
        if (!ok) warning = "gui.riffcraft.device_disconnected";
        return ok;
    }

    /** 用的是系统默认设备，而系统默认设备变了（例如插拔耳机）。 */
    public boolean defaultDeviceChanged(String inputName, String outputName) {
        return DefaultDeviceWatch.shouldReopen(inputName, inDev.id(), CoreAudioDevices.getInt(SYSTEM_OBJECT, PROP_DEFAULT_INPUT, SCOPE_GLOBAL))
                || DefaultDeviceWatch.shouldReopen(outputName, outDev.id(), CoreAudioDevices.getInt(SYSTEM_OBJECT, PROP_DEFAULT_OUTPUT, SCOPE_GLOBAL));
    }

    public int underruns() { return underruns; }

    /** 诊断信息（每次调用后输出峰值清零）。 */
    public String diag() {
        String d = String.format("in=%s(%d) out=%s ioIn=%d ioOut=%d maxCbIn=%d maxCbOut=%d ring=%d underruns=%d drops=%d outPeak=%.3f",
                inDev.name(), channel, outDev.name(), inIo, outIo, maxInFrames, maxOutFrames, ring.available(), underruns, drops, outPeak);
        outPeak = 0;
        return d;
    }
    public String warning() { return warning; }

    private void setBufferSize(Pointer unit) {
        int st = AudioToolbox.I.AudioUnitSetProperty(unit, PROP_BUFFER_FRAME_SIZE, UNIT_SCOPE_GLOBAL, 0, intMem(blockFrames), 4);
        if (st != 0) LOG.warn("CoreAudio: could not set I/O buffer to {} frames (OSStatus {})", blockFrames, st);
    }

    private static Pointer newHalUnit() {
        Pointer comp = AudioToolbox.I.AudioComponentFindNext(null, componentDescription());
        if (comp == null) throw new IllegalStateException("AUHAL component not found");
        PointerByReference ref = new PointerByReference();
        check(AudioToolbox.I.AudioComponentInstanceNew(comp, ref), "create AUHAL");
        return ref.getValue();
    }

    private static Memory intMem(int v) {
        Memory m = new Memory(4);
        m.setInt(0, v);
        return m;
    }

    private static Memory callbackStruct(RenderCallback cb) {
        Memory m = new Memory(16);
        m.setPointer(0, CallbackReference.getFunctionPointer(cb));
        m.setPointer(8, Pointer.NULL);
        return m;
    }

    @Override
    public void close() {
        // 先停设备再清处理器：停止前的最后几个回调仍走效果链（或静音），不会放出原始信号
        for (Pointer u : new Pointer[]{outUnit, inUnit}) if (u != null) AudioToolbox.I.AudioOutputUnitStop(u);
        processor = null;
        for (Pointer u : new Pointer[]{outUnit, inUnit}) {
            if (u == null) continue;
            AudioToolbox.I.AudioUnitUninitialize(u);
            AudioToolbox.I.AudioComponentInstanceDispose(u);
        }
        outUnit = inUnit = null;
    }
}
