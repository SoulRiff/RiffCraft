package dev.riffcraft.jam.codec;

import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import io.github.jaredmdobson.concentus.OpusException;

/**
 * Opus 编解码封装（Concentus，纯 Java）：48 kHz 单声道、20 ms 一帧（960 样本）。
 * 编码器：AUDIO（音乐）模式、复杂度 5、VBR，暂不开 FEC。构造后每次调用不再分配内存。
 * 实例非线程安全。
 * 注意：Concentus 每次调用约分配 100 KB，因此绝不能在音频回调线程上使用本编解码器。
 */
public final class OpusCodec {
    public static final int SAMPLE_RATE = 48000;
    public static final int FRAME = 960;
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

        /** 编码一帧（960 个 float，超出 [-1,1] 的被截断）；返回写入 out 的字节数。 */
        public int encode(float[] pcm20ms, byte[] out) {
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

        /** 解码一个包到 out（至少 960 个 float）；返回样本数。 */
        public int decode(byte[] pkt, int len, float[] out) {
            return run(pkt, len, out);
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
