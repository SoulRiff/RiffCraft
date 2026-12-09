package dev.riffcraft.audio.io;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.*;
import java.util.ArrayList;
import java.util.List;

/** 基于 javax.sound 的后备实现。macOS 上延迟较高。 */
public final class JavaSoundBackend implements AudioBackend {
    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    private static final float SR = 48000f;
    /** 线路缓冲按"最长 2048 帧的设备周期"也装得下来申请；实际排多少由 {@link OutputQueuePolicy} 控制，不是缓冲大小。 */
    private static final int MAX_ASSUMED_UPDATE = 2048;
    private final Declick declick = new Declick(SR);
    private long framesWritten, lastPos = -1;
    private OutputQueueControl queue;
    private UpdateSizeLearner learner;
    private int updateFrames, lineBlocks;
    private boolean running;

    private TargetDataLine in;
    private SourceDataLine out;
    private int blockFrames, inChannels;
    private byte[] inBytes, outBytes;
    private short[] outShorts;
    private String warning = "";
    private String inputName = "default";
    private long blocksRead, startNs;
    private boolean stalled, inputFallback;
    /** 按名字找到并打开的输入 mixer 名；用的是系统默认时为 null。 */
    private String openedMixer;

    public static List<String> listInputDevices() {
        List<String> names = new ArrayList<>();
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            for (Line.Info li : AudioSystem.getMixer(info).getTargetLineInfo()) {
                if (li instanceof DataLine.Info) { names.add(info.getName()); break; }
            }
        }
        return names;
    }

    public static List<String> listOutputDevices() {
        List<String> names = new ArrayList<>();
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            for (Line.Info li : AudioSystem.getMixer(info).getSourceLineInfo()) {
                if (li instanceof DataLine.Info && SourceDataLine.class.isAssignableFrom(((DataLine.Info) li).getLineClass())) {
                    names.add(info.getName()); break;
                }
            }
        }
        return names;
    }

    private <T extends Line> T findLine(Class<T> type, String device, AudioFormat fmt) throws LineUnavailableException {
        DataLine.Info info = new DataLine.Info(type, fmt);
        if (!device.isEmpty()) {
            for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
                if (mi.getName().equals(device)) {
                    Mixer m = AudioSystem.getMixer(mi);
                    if (m.isLineSupported(info)) {
                        if (type == TargetDataLine.class) openedMixer = mi.getName();
                        return type.cast(m.getLine(info));
                    }
                }
            }
            boolean input = type == TargetDataLine.class;
            if (input) inputFallback = true;
            warning = (input ? "gui.riffcraft.input_fallback|" : "gui.riffcraft.output_fallback|") + device + "|" + "default";
            LOG.warn("Device '{}' does not support {}, falling back to default", device, fmt);
        }
        return type.cast(AudioSystem.getLine(info));
    }

    @Override
    public void open(String inputDevice, String outputDevice, int blockFrames) throws Exception {
        try {
            doOpen(inputDevice, outputDevice, blockFrames);
        } catch (Exception e) {
            close();   // 打开到一半失败：把已经打开的输入线关掉，不泄漏设备
            throw e;
        }
    }

    private void doOpen(String inputDevice, String outputDevice, int blockFrames) throws Exception {
        this.blockFrames = blockFrames;
        inputName = inputDevice.isEmpty() ? "default" : inputDevice;
        AudioFormat stereo = new AudioFormat(SR, 16, 2, true, false);
        AudioFormat mono = new AudioFormat(SR, 16, 1, true, false);
        try {
            in = findLine(TargetDataLine.class, inputDevice, stereo);
            in.open(stereo, blockFrames * 4 * 4);
            inChannels = 2;
        } catch (Exception e) {
            if (in != null) in.close();
            openedMixer = null;   // 立体声那次的结果作废，按单声道重新找
            inputFallback = false;
            warning = "";
            in = findLine(TargetDataLine.class, inputDevice, mono);
            in.open(mono, blockFrames * 2 * 4);
            inChannels = 1;
        }
        out = findLine(SourceDataLine.class, outputDevice, stereo);
        out.open(stereo, blockFrames * 4 * OutputQueuePolicy.forDevice(MAX_ASSUMED_UPDATE, blockFrames).buffersNeeded());
        inBytes = new byte[blockFrames * 2 * inChannels];
        outShorts = new short[blockFrames * 2];
        outBytes = new byte[blockFrames * 4];
        // Java Sound 查不到设备的混音周期：先按实际线路缓冲的一半（最多 10 ms）估，播放时再从帧位置每次跳多少学
        int lineFrames = out.getBufferSize() / 4;
        lineBlocks = lineFrames / blockFrames;
        updateFrames = Math.max(blockFrames, Math.min(SR_INT / 100, lineFrames / 2));
        learner = new UpdateSizeLearner(updateFrames, MAX_ASSUMED_UPDATE, SR_INT / blockFrames);
        setPolicy(updateFrames);
        LOG.info("Java Sound output: line buffer={} frames ({} blocks), assumed update={} frames, queue target={} blocks, drop at {}",
                lineFrames, lineBlocks, updateFrames, queue.policy().targetBlocks(), queue.policy().maxBlocks());
        in.start();
        startNs = System.nanoTime();   // 输出线路攒够目标块数再 start
    }

    private static final int SR_INT = (int) SR;

    /** 按设备周期换策略；最多排到线路缓冲装得下的块数（再留一块）。换策略时计数、长出来的目标和修剪窗口都保留。 */
    private void setPolicy(int update) {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(update, blockFrames);
        int cap = Math.max(2, lineBlocks - 1);
        if (p.maxBlocks() > cap) {
            int t = Math.min(p.targetBlocks(), cap - 1);
            p = new OutputQueuePolicy(t, cap, t, p.periodBlocks());
        }
        if (queue == null) queue = new OutputQueueControl(p, SR_INT / blockFrames);
        else queue.retune(p);
    }

    @Override
    public boolean readBlock(int channel, float gain, float[] buf) {
        // 先等数据够一块（最多 200 ms），避免设备卡住或被拔时 read 永久阻塞
        long deadline = System.nanoTime() + 200_000_000L;
        while (in.available() < inBytes.length) {
            if (System.nanoTime() > deadline) {
                warning = "gui.riffcraft.device_disconnected";
                // 按名字打开的输入已经不在设备列表里 → 是被拔掉了，报断开；不当卡住去重开（会悄悄开到默认麦克风）
                stalled = openedMixer == null || listInputDevices().contains(openedMixer);
                if (stalled) LOG.warn(CaptureStallPolicy.describe(inputName, in.available(), blocksRead, false, (System.nanoTime() - startNs) / 1_000_000));
                else LOG.warn("Java Sound input '{}' is no longer listed (read timed out); treating it as disconnected", openedMixer);
                return false;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(200_000);
        }
        int read = 0;
        while (read < inBytes.length) {
            int r = in.read(inBytes, read, inBytes.length - read);
            if (r <= 0) return false;
            read += r;
        }
        blocksRead++;
        PcmCodec.extractChannel(inBytes, inChannels, Math.min(channel, inChannels - 1), gain, buf, blockFrames);
        return true;
    }

    @Override
    public void writeBlock(float[] mono, float gainL, float gainR) {
        long pos = out.getLongFramePosition();
        // 两次写之间帧位置跳了多少 = 设备一次取走的量和采集一阵间隔里较大的那个，正是队列要扛住的量。
        // UpdateSizeLearner：每秒取最大一跳，连续 3 秒都更大且一致才换（零星的 GC 卡顿不算），只往大了换
        if (running && lastPos >= 0 && learner.onStep(pos - lastPos)) {
            updateFrames = learner.current();
            setPolicy(updateFrames);
            LOG.info("Java Sound output: learned update={} frames, queue target={} blocks, drop at {}",
                    updateFrames, queue.policy().targetBlocks(), queue.policy().maxBlocks());
        }
        lastPos = pos;
        int queuedBlocks = (int) Math.max(0, (framesWritten - pos) / blockFrames);
        // 写进去的都已经播完（断流，线路在放静音）：停下线路，重新攒够目标块数再开始
        boolean underran = running && pos >= framesWritten;
        if (underran) { out.stop(); running = false; queuedBlocks = 0; framesWritten = pos; }   // 对齐计数：线路若把静音也算进位置，不会一直判成断流
        // 有没有地方写：直接问线路（推算的排队块数可能和线路实际不符），保证下面的 write 不会阻塞音频线程
        OutputQueueControl.Action action = queue.onBlock(running, underran, queuedBlocks, out.available() >= outBytes.length);
        if (action == OutputQueueControl.Action.DROP) {   // 真积压：丢掉这一块；下一块和被丢那块的开头交叉淡化，不硬切
            declick.drop(mono, 0, blockFrames);
            return;
        }
        if (queue.fadeIn()) declick.gap();   // 新一轮的第一块从 0 淡入
        declick.clean(mono, blockFrames);
        PcmCodec.toStereo16(mono, gainL, gainR, outShorts, blockFrames);
        for (int i = 0; i < outShorts.length; i++) {
            outBytes[i * 2] = (byte) outShorts[i];
            outBytes[i * 2 + 1] = (byte) (outShorts[i] >> 8);
        }
        out.write(outBytes, 0, outBytes.length);
        framesWritten += blockFrames;
        if (action == OutputQueueControl.Action.QUEUE_AND_PLAY) { out.start(); running = true; }
    }

    @Override
    public String outputStats() {
        OutputQueueControl q = queue;
        return q == null ? "" : "outDrops=" + q.drops() + " outRestarts=" + q.restarts()
                + " outTarget=" + q.policy().targetBlocks() + " update=" + updateFrames;
    }

    @Override
    public LatencyEstimate latency() {
        if (in == null || out == null) return LatencyEstimate.UNKNOWN;
        int inFrames = in.available() / (2 * inChannels);  // 已采集但还没读走的帧
        int outQueuedFrames = (out.getBufferSize() - out.available()) / 4;
        return new LatencyEstimate(LatencyEstimate.framesToMs(inFrames, SR), LatencyEstimate.framesToMs(blockFrames, SR),
                LatencyEstimate.framesToMs(outQueuedFrames, SR), 0);
    }

    @Override public String name() { return "Java Sound"; }
    @Override public String warning() { return warning; }
    @Override public boolean stalled() { return stalled; }
    @Override public boolean inputFellBack() { return inputFallback; }

    @Override
    public void close() {
        if (in != null) { in.stop(); in.close(); in = null; }
        if (out != null) { out.stop(); out.flush(); out.close(); out = null; }
    }
}
