package dev.riffcraft.jam.codec;

import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import io.github.jaredmdobson.concentus.OpusException;

/**
 * Opus 编解码封装（Concentus，纯 Java）：48 kHz 单声道、20 ms 一帧（960 样本）。
 * 编码器：AUDIO（音乐）模式、复杂度 5、VBR，暂不开 FEC。包装层本身不分配内存（暂存缓冲在构造时分配），
 * 但 Concentus 内部每次调用约分配 100 KB，因此绝不能在音频回调线程上使用本编解码器。
 * <p>线程：实例非线程安全，且带状态——每路发出的流用一个 Encoder，每个远端声音用一个 Decoder，不要共享。
 * <p>缓冲：输入至少 960 个 float；输出至少 960 个 float；编码输出字节数组建议 1275（Opus 单包上限）。
 */
public final class OpusCodec {
    public static final int SAMPLE_RATE = 48000;
    public static final int FRAME = 960;
    /** 编码输出缓冲的最小长度（Opus 单包上限）。 */
    public static final int MAX_PACKET = 1275;
    private static final int COMPLEXITY = 5;

    private OpusCodec() {}

    public static Encoder encoder(int bitrateBps) { return new Encoder(bitrateBps); }

    public static Decoder decoder() { return new Decoder(); }

    public static final class Encoder {
        private final OpusEncoder enc;
        private final short[] scratch = new short[FRAME];

        private Encoder(int bitrateBps) {
            try {
                enc = new OpusEncoder(SAMPLE_RATE, 1, OpusApplication.OPUS_APPLICATION_AUDIO);
            } catch (OpusException e) {
                throw new IllegalStateException(e);
            }
            enc.setBitrate(bitrateBps);
            enc.setComplexity(COMPLEXITY);
            enc.setUseVBR(true);
            enc.setUseInbandFEC(false);
        }

        /** 编码器延迟（样本）：输入的第 i 个样本出现在解码输出的第 i + lookahead 个附近。 */
        public int lookahead() { return enc.getLookahead(); }

        /**
         * 编码一帧（pcm20ms 至少 960 个 float，超出 [-1,1] 的被截断，NaN 当 0）；返回写入 out 的字节数。
         * @throws IllegalStateException out 短于 {@link #MAX_PACKET}（1275，Opus 单包上限；更小的缓冲会让 Concentus 悄悄截断码率）或编码器内部出错
         */
        public int encode(float[] pcm20ms, byte[] out) {
            if (out.length < MAX_PACKET) throw new IllegalStateException("out buffer must be >= " + MAX_PACKET + " bytes");
            for (int i = 0; i < FRAME; i++) {
                float v = pcm20ms[i];
                if (!(v > -1f)) v = v != v ? 0f : -1f;   // NaN -> 0
                else if (v > 1f) v = 1f;
                scratch[i] = (short) Math.round(v * 32767f);
            }
            try {
                return enc.encode(scratch, 0, FRAME, out, 0, out.length);
            } catch (OpusException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public static final class Decoder {
        private final OpusDecoder dec;
        private final short[] scratch = new short[FRAME];

        private Decoder() {
            try {
                dec = new OpusDecoder(SAMPLE_RATE, 1);
            } catch (OpusException e) {
                throw new IllegalStateException(e);
            }
        }

        private int badPackets;

        /** 累计的坏包数（被丢弃并改走丢包补偿的包）。 */
        public int badPackets() { return badPackets; }

        /**
         * 解码一个包到 out（至少 960 个 float）；返回样本数。永不抛异常（包来自网络，不可信）：
         * pkt 为空、len 不合法或 Concentus 解码失败时，计入 {@link #badPackets()} 并改用 {@link #conceal}。
         */
        public int decode(byte[] pkt, int len, float[] out) {
            if (pkt == null || len <= 0 || len > pkt.length) { badPackets++; return conceal(out); }
            try {
                return run(pkt, len, out);
            } catch (RuntimeException e) {   // OpusException 在 run 里已转成 IllegalStateException
                badPackets++;
                return conceal(out);
            }
        }

        /** 丢包补偿：生成一帧 PLC 输出；返回样本数。 */
        public int conceal(float[] out) {
            return run(null, 0, out);
        }

        private int run(byte[] pkt, int len, float[] out) {
            int n;
            try {
                n = dec.decode(pkt, 0, len, scratch, 0, FRAME, false);
            } catch (OpusException e) {
                throw new IllegalStateException(e);
            }
            for (int i = 0; i < n; i++) out[i] = scratch[i] * (1f / 32768f);
            return n;
        }
    }
}
