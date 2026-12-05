package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;

import static dev.riffcraft.audio.io.wasapi.WasapiIds.*;
import static org.junit.jupiter.api.Assertions.*;

/** 采集路径的格式 / SILENT 处理，以及探针诊断计数器（glitch 定义、欠载原因、输入证据）。 */
class WasapiDuplexDiagTest {
    private static final WasapiFormat.Format INT16_2CH = WasapiFormat.of(WasapiFormat.Kind.INT16, 48000, 2);

    /** 按脚本给包：每个包 = 字节 + 标志。copy 只能在 GetBuffer 之后、ReleaseBuffer 之前，且不超过包大小。 */
    static final class ScriptCapture implements WasapiApi.Capture {
        record Pkt(byte[] data, int frames, int flags) {}
        final ArrayDeque<Pkt> q = new ArrayDeque<>();
        final int frameBytes;
        Pkt cur;
        int copies;
        ScriptCapture(int frameBytes) { this.frameBytes = frameBytes; }
        void add(byte[] d, int flags) { q.add(new Pkt(d, d.length / frameBytes, flags)); }
        @Override public int getNextPacketSize() { return S_OK; }
        @Override public int nextPacketFrames() { return q.isEmpty() ? 0 : q.peek().frames; }
        @Override public int getBuffer() {
            if (q.isEmpty()) return AUDCLNT_S_BUFFER_EMPTY;
            cur = q.poll();
            return S_OK;
        }
        @Override public int frames() { return cur.frames; }
        @Override public int flags() { return cur.flags; }
        @Override public void copy(byte[] dst, int bytes) {
            assertNotNull(cur, "copy after ReleaseBuffer");
            assertTrue(bytes <= cur.data.length, "copy beyond the packet");
            copies++;
            System.arraycopy(cur.data, 0, dst, 0, bytes);
        }
        @Override public int releaseBuffer(int frames) { assertEquals(cur.frames, frames); cur = null; return S_OK; }
        @Override public boolean isDirect() { return true; }
        @Override public void release() {}
    }

    private static byte[] int16Stereo(int frames, short l, short r) {
        byte[] b = new byte[frames * 4];
        for (int i = 0; i < frames; i++) {
            b[4 * i] = (byte) l; b[4 * i + 1] = (byte) (l >> 8);
            b[4 * i + 2] = (byte) r; b[4 * i + 3] = (byte) (r >> 8);
        }
        return b;
    }

    private static WasapiDuplex duplex(ScriptCapture cap, boolean exclusive, int pad) {
        return new WasapiDuplex(cap, new WasapiDuplexSimTest.SimRender(144), new WasapiDuplexSimTest.SimClient(pad),
                INT16_2CH, WasapiFormat.of(WasapiFormat.Kind.FLOAT32, 48000, 2), 0, exclusive, 144, 144, 144, 144);
    }

    /** (b)：INT16 立体声采集，按采集格式的帧大小和声道 0 取样；右声道满幅不能漏到左声道。 */
    @Test void int16StereoCaptureReadsChannel0WithCaptureStride() {
        ScriptCapture cap = new ScriptCapture(4);
        cap.add(int16Stereo(144, (short) 0x0010, (short) 0x8000), 0);   // 左 16/32768，右 -1.0
        WasapiDuplex d = duplex(cap, true, 0);
        assertEquals(S_OK, d.captureWake());
        WasapiDuplex.Stats s = d.stats();
        assertEquals(16f / 32768f, s.inMax, 0f);
        assertEquals(144, s.inSamples);
        assertEquals(144, s.inHist[2]);   // (1e-4, 1e-2]
        assertArrayEquals(new byte[]{0x10, 0, 0, (byte) 0x80, 0x10, 0, 0, (byte) 0x80}, s.firstBytes);
        assertEquals(0, s.firstNonSilentPkt);
    }

    /** (a)：SILENT 包的内容是未定义的（这里塞满幅垃圾），必须当 0，不能读。 */
    @Test void silentPacketContentsAreIgnored() {
        ScriptCapture cap = new ScriptCapture(4);
        cap.add(int16Stereo(144, (short) 0x7FFF, (short) 0x7FFF), AUDCLNT_BUFFERFLAGS_SILENT);
        WasapiDuplex d = duplex(cap, true, 0);
        d.captureWake();
        WasapiDuplex.Stats s = d.stats();
        assertEquals(0, cap.copies);
        assertEquals(0f, s.inMax);
        assertEquals(144, s.inHist[0]);
        assertEquals(-1, s.firstNonSilentPkt);
        assertEquals(1, s.silentPackets);
    }

    /** 输入证据：最大值的位置（帧序号、包序号、标志）和直方图。 */
    @Test void inputPeakIsLocated() {
        ScriptCapture cap = new ScriptCapture(4);
        cap.add(int16Stereo(144, (short) 0, (short) 0), 0);
        byte[] p = int16Stereo(144, (short) 0, (short) 0);
        p[4 * 10] = 0; p[4 * 10 + 1] = (byte) 0x7E;   // 帧 144+10：0x7E00/32768 ≈ 0.984
        cap.add(p, AUDCLNT_BUFFERFLAGS_TIMESTAMP_ERROR);
        WasapiDuplex d = duplex(cap, true, 0);
        d.captureWake();
        WasapiDuplex.Stats s = d.stats();
        assertEquals(0x7E00 / 32768f, s.inMax, 0f);
        assertEquals(154, s.inMaxFrame);
        assertEquals(1, s.inMaxPkt);
        assertEquals(AUDCLNT_BUFFERFLAGS_TIMESTAMP_ERROR, s.inMaxFlags);
        assertEquals(1, s.tsErrPackets);
        assertEquals(1, s.inHist[4]);
        assertEquals(1.0 / 288, s.nonZeroFraction(), 1e-9);
        assertTrue(s.hint().contains("start-up transient"), s.hint());
    }

    /** glitch 定义：SILENT+DISCONTINUITY = 设备空闲（不算），空闲后第一包 = 开始流动（不算），持续送数据时 = 真 glitch。 */
    @Test void idleDiscontinuitiesAreNotGlitches() {
        ScriptCapture cap = new ScriptCapture(4);
        int disc = AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY, sil = AUDCLNT_BUFFERFLAGS_SILENT;
        byte[] z = int16Stereo(48, (short) 1, (short) 1);
        cap.add(z, disc);            // 开始后第一包：正常
        cap.add(z, disc | sil);      // 空闲
        cap.add(z, disc | sil);      // 空闲
        cap.add(z, disc);            // 从空闲开始流动
        cap.add(z, 0);
        cap.add(z, disc);            // 持续送数据时丢了：真 glitch
        WasapiDuplex d = duplex(cap, true, 0);
        d.captureWake();
        WasapiDuplex.Stats s = d.stats();
        assertEquals(1, d.glitches());
        assertEquals(1, s.discGlitches);
        assertEquals(2, s.idleDiscPackets);
        assertEquals(1, s.resumeDiscPackets);
        assertEquals(5, s.discPackets);
        assertEquals(6, s.capPackets);
        assertEquals(48, s.pktMin);
        assertEquals(48, s.pktMax);
    }

    /** 欠载按原因：环形缓冲空 vs 有数据但不够渲染要的。 */
    @Test void underrunsAreSplitByCause() {
        ScriptCapture cap = new ScriptCapture(4);
        WasapiDuplex d = duplex(cap, true, 0);
        d.processor((b, n, g) -> {});
        d.renderWake();                                 // 什么都没有：ring 空
        cap.add(int16Stereo(100, (short) 1, (short) 1), 0);
        d.renderWake();                                 // 100 < 144：不够
        WasapiDuplex.Stats s = d.stats();
        assertEquals(1, s.urEmpty);
        assertEquals(1, s.urShort);
        assertEquals(2, s.underruns());
        assertEquals(-1, s.padMin);                     // 独占：不读 padding
    }

    @Test void sharedRenderRecordsPadding() {
        ScriptCapture cap = new ScriptCapture(4);
        WasapiDuplex d = duplex(cap, false, 40);
        d.renderWake();
        WasapiDuplex.Stats s = d.stats();
        assertEquals(40, s.padMin);
        assertEquals(40, s.padMax);
    }
}
