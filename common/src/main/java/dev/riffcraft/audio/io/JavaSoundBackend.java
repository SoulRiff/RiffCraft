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
    private final OutputQueuePolicy policy = OutputQueuePolicy.DEFAULT;
    private final Declick declick = new Declick(SR);
    private long framesWritten;

    private TargetDataLine in;
    private SourceDataLine out;
    private int blockFrames, inChannels;
    private byte[] inBytes, outBytes;
    private short[] outShorts;
    private String warning = "";
    private String inputName = "default";
    private long blocksRead, startNs;
    private boolean stalled;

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
                    if (m.isLineSupported(info)) return type.cast(m.getLine(info));
                }
            }
            warning = "gui.riffcraft.input_fallback|" + device + "|" + "default";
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
            in = findLine(TargetDataLine.class, inputDevice, mono);
            in.open(mono, blockFrames * 2 * 4);
            inChannels = 1;
        }
        out = findLine(SourceDataLine.class, outputDevice, stereo);
        out.open(stereo, blockFrames * 4 * policy.maxBlocks());
        inBytes = new byte[blockFrames * 2 * inChannels];
        outShorts = new short[blockFrames * 2];
        outBytes = new byte[blockFrames * 4];
        in.start();
        out.start();
        startNs = System.nanoTime();
    }

    @Override
    public boolean readBlock(int channel, float gain, float[] buf) {
        // 先等数据够一块（最多 200 ms），避免设备卡住或被拔时 read 永久阻塞
        long deadline = System.nanoTime() + 200_000_000L;
        while (in.available() < inBytes.length) {
            if (System.nanoTime() > deadline) {
                warning = "gui.riffcraft.device_disconnected";
                stalled = true;
                LOG.warn(CaptureStallPolicy.describe(inputName, in.available(), blocksRead, false, (System.nanoTime() - startNs) / 1_000_000));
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
        int queuedBlocks = (out.getBufferSize() - out.available()) / outBytes.length;
        if (policy.shouldDrop(queuedBlocks)) {   // 积压：丢掉这一块；下一块和被丢那块的开头交叉淡化，不硬切
            declick.drop(mono, 0, blockFrames);
            return;
        }
        // 写进去的都已经播完（第一次启动或断流，线路在放静音）：这一块从 0 淡入
        if (out.available() >= out.getBufferSize() && out.getLongFramePosition() >= framesWritten) declick.gap();
        declick.clean(mono, blockFrames);
        PcmCodec.toStereo16(mono, gainL, gainR, outShorts, blockFrames);
        for (int i = 0; i < outShorts.length; i++) {
            outBytes[i * 2] = (byte) outShorts[i];
            outBytes[i * 2 + 1] = (byte) (outShorts[i] >> 8);
        }
        out.write(outBytes, 0, outBytes.length);
        framesWritten += blockFrames;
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

    @Override
    public void close() {
        if (in != null) { in.stop(); in.close(); in = null; }
        if (out != null) { out.stop(); out.flush(); out.close(); out = null; }
    }
}
