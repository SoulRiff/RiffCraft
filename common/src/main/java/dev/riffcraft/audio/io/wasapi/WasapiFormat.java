package dev.riffcraft.audio.io.wasapi;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * WASAPI 设备样本格式：候选表、协商、与内部 float 块的互转。纯 Java（无 JNA / MC）。
 *
 * <p>转换函数只用 {@link ByteBuffer} 的绝对 get/put（逐字节小端拼装），与缓冲区自身字节序无关，
 * 不分配对象；第 3 步可直接传 {@code Pointer.getByteBuffer(...)} 包装的原生内存，零拷贝。
 */
public final class WasapiFormat {
    private WasapiFormat() {}

    /** 候选顺序即协商优先级。 */
    public enum Kind { FLOAT32, INT32, INT24_IN_32, INT24, INT16 }

    /**
     * 设备格式；字段与 WAVEFORMATEXTENSIBLE 对应：containerBytes = wBitsPerSample/8，
     * validBits = wValidBitsPerSample，isFloat 决定 SubFormat（IEEE_FLOAT / PCM）。
     */
    public record Format(Kind kind, int containerBytes, int validBits, boolean isFloat, int rate, int channels) {
        public int frameBytes() { return containerBytes * channels; }

        /** WAVEFORMATEXTENSIBLE.dwChannelMask：单声道 FRONT_CENTER 0x4，立体声 0x3，其余标准 KSAUDIO_SPEAKER_*。 */
        public int channelMask() {
            return switch (channels) {
                case 1 -> 0x4;
                case 2 -> 0x3;
                case 4 -> 0x33;        // QUAD
                case 6 -> 0x3F;        // 5.1
                case 8 -> 0x63F;       // 7.1
                default -> channels >= 31 ? 0 : (1 << channels) - 1;
            };
        }
    }

    public static Format of(Kind k, int rate, int channels) {
        return switch (k) {
            case FLOAT32 -> new Format(k, 4, 32, true, rate, channels);
            case INT32 -> new Format(k, 4, 32, false, rate, channels);
            case INT24_IN_32 -> new Format(k, 4, 24, false, rate, channels);
            case INT24 -> new Format(k, 3, 24, false, rate, channels);
            case INT16 -> new Format(k, 2, 16, false, rate, channels);
        };
    }

    /**
     * 协商：采样率优先 48000、44100，其余按给定顺序；每个采样率下按 float32 → int32 → int24-in-32 → int24 → int16。
     * 返回第一个 supported 为真的格式。
     *
     * <p>共享 / 共享低延迟模式：rates 只传 {mixRate}，且 predicate 必须把 IsFormatSupported 的 S_FALSE
     * （给出最接近格式）视为不支持。
     */
    public static Optional<Format> negotiate(int[] rates, int channels, Predicate<Format> supported) {
        int[] order = new int[rates.length];
        int n = 0;
        for (int pref : new int[]{48000, 44100}) for (int r : rates) if (r == pref && !has(order, n, r)) order[n++] = r;
        for (int r : rates) if (!has(order, n, r)) order[n++] = r;
        Kind[] kinds = Kind.values();
        for (int i = 0; i < n; i++) {
            for (Kind k : kinds) {
                Format f = of(k, order[i], channels);
                if (supported.test(f)) return Optional.of(f);
            }
        }
        return Optional.empty();
    }

    private static boolean has(int[] a, int n, int v) {
        for (int i = 0; i < n; i++) if (a[i] == v) return true;
        return false;
    }

    // ---- 设备字节 → float ----

    /**
     * 从交错设备数据取一个声道到 out（channel &lt; 0 时取所有声道平均）。
     * @param byteOffset 第一帧在 src 内的字节偏移（绝对索引，不改 position）
     */
    public static void toFloat(ByteBuffer src, int byteOffset, Format f, int channel, float[] out, int frames) {
        final int cb = f.containerBytes();
        final int fb = f.frameBytes();
        final int chs = f.channels();
        if (channel >= chs) channel = chs - 1;
        if (channel < 0) {
            final float inv = 1f / chs;
            for (int i = 0; i < frames; i++) {
                int base = byteOffset + i * fb;
                float sum = 0;
                for (int c = 0; c < chs; c++) sum += sample(src, base + c * cb, f.kind());
                out[i] = sum * inv;
            }
        } else {
            for (int i = 0; i < frames; i++) out[i] = sample(src, byteOffset + i * fb + channel * cb, f.kind());
        }
    }

    private static float sample(ByteBuffer b, int o, Kind k) {
        switch (k) {
            case FLOAT32:
                return Float.intBitsToFloat(le32(b, o));
            case INT32:
                return (float) (le32(b, o) * (1.0 / 2147483648.0));
            case INT24_IN_32:
                return (le32(b, o) >> 8) * (1f / 8388608f); // 左对齐：算术右移 8 位保留符号，丢弃低 8 位
            case INT24: {
                int v = (b.get(o) & 0xff) | ((b.get(o + 1) & 0xff) << 8) | (b.get(o + 2) << 16); // 最高字节带符号
                return v * (1f / 8388608f);
            }
            default: { // INT16
                short s = (short) ((b.get(o) & 0xff) | (b.get(o + 1) << 8));
                return s * (1f / 32768f);
            }
        }
    }

    private static int le32(ByteBuffer b, int o) {
        return (b.get(o) & 0xff) | ((b.get(o + 1) & 0xff) << 8) | ((b.get(o + 2) & 0xff) << 16) | (b.get(o + 3) << 24);
    }

    // ---- float → 设备字节 ----

    /**
     * 单声道 float 块 → 交错设备数据。声道 0 乘 gainL、声道 1 乘 gainR，其余声道写静音；
     * 单声道设备用 (gainL+gainR)/2。结果限幅到 [-1,1]（NaN → 0），整数格式四舍五入（半值远离零）。
     */
    public static void fromFloat(float[] mono, float gainL, float gainR, ByteBuffer dst, int byteOffset, Format f, int frames) {
        final int cb = f.containerBytes();
        final int fb = f.frameBytes();
        final int chs = f.channels();
        final float g0 = chs == 1 ? 0.5f * (gainL + gainR) : gainL;
        for (int i = 0; i < frames; i++) {
            int base = byteOffset + i * fb;
            float x = mono[i];
            put(dst, base, f.kind(), x * g0);
            if (chs > 1) put(dst, base + cb, f.kind(), x * gainR);
            for (int c = 2; c < chs; c++) put(dst, base + c * cb, f.kind(), 0f);
        }
    }

    /** SPEAKER_FRONT_LEFT / RIGHT / CENTER（dwChannelMask 位）。 */
    static final int SPEAKER_FL = 0x1, SPEAKER_FR = 0x2, SPEAKER_FC = 0x4;

    /**
     * 立体声（左、右）在设备帧里放到哪两个声道：返回 {左下标, 右下标}，两个相同 = 把 (L+R)/2 写进那一个声道。
     * 声道按 dwChannelMask 的位从低到高排列：有 FL、FR 时就是它们的位置（所有 KSAUDIO_SPEAKER_* 布局里都是 0、1）；
     * 单声道设备或只有 FC 没有 FL/FR 的布局 → 下混到那个声道（FC 的位置，或 0）；掩码为 0（未指定）→ 0、1。
     * 只在打开时调（会分配一个小数组）。
     */
    public static int[] stereoSlots(int channels, int channelMask) {
        if (channels <= 1) return new int[]{0, 0};
        if (channelMask == 0) return new int[]{0, 1};
        boolean fl = (channelMask & SPEAKER_FL) != 0, fr = (channelMask & SPEAKER_FR) != 0;
        if (fl && fr) return new int[]{slot(channelMask, SPEAKER_FL, channels), slot(channelMask, SPEAKER_FR, channels)};
        if ((channelMask & SPEAKER_FC) != 0) {
            int c = slot(channelMask, SPEAKER_FC, channels);
            return new int[]{c, c};
        }
        return new int[]{0, 1};
    }

    private static int slot(int mask, int bit, int channels) {
        int i = Integer.bitCount(mask & (bit - 1));
        return Math.min(i, channels - 1);
    }

    /**
     * 交错立体声 float（L, R, L, R…）→ 交错设备数据：左右写到 {@link #stereoSlots} 给的两个声道，其余声道写静音；
     * 两个下标相同时写 (L+R)/2。限幅、量化同 {@link #fromFloat}。零分配。
     */
    public static void fromStereo(float[] lr, ByteBuffer dst, int byteOffset, Format f, int frames, int left, int right) {
        final int cb = f.containerBytes();
        final int fb = f.frameBytes();
        final int chs = f.channels();
        final Kind k = f.kind();
        final boolean down = left == right;
        for (int i = 0; i < frames; i++) {
            int base = byteOffset + i * fb;
            float l = lr[2 * i], r = lr[2 * i + 1];
            for (int c = 0; c < chs; c++) {
                float v;
                if (down) v = c == left ? 0.5f * (l + r) : 0f;
                else v = c == left ? l : c == right ? r : 0f;
                put(dst, base + c * cb, k, v);
            }
        }
    }

    private static void put(ByteBuffer b, int o, Kind k, float x) {
        if (x != x) x = 0f; // NaN
        if (x > 1f) x = 1f; else if (x < -1f) x = -1f;
        switch (k) {
            case FLOAT32:
                putLe32(b, o, Float.floatToRawIntBits(x));
                break;
            case INT32:
                putLe32(b, o, quant(x, 2147483648.0, -2147483648L, 2147483647L));
                break;
            case INT24_IN_32:
                putLe32(b, o, quant(x, 8388608.0, -8388608L, 8388607L) << 8);
                break;
            case INT24: {
                int v = quant(x, 8388608.0, -8388608L, 8388607L);
                b.put(o, (byte) v);
                b.put(o + 1, (byte) (v >> 8));
                b.put(o + 2, (byte) (v >> 16));
                break;
            }
            default: { // INT16
                int v = quant(x, 32768.0, -32768L, 32767L);
                b.put(o, (byte) v);
                b.put(o + 1, (byte) (v >> 8));
            }
        }
    }

    /** 四舍五入（半值远离零）并钳到 [lo, hi]。 */
    private static int quant(float x, double scale, long lo, long hi) {
        double v = x * scale;
        long r = (long) (v + (v < 0 ? -0.5 : 0.5)); // (long) 向零截断 ⇒ 半值远离零
        if (r < lo) r = lo; else if (r > hi) r = hi;
        return (int) r;
    }

    private static void putLe32(ByteBuffer b, int o, int v) {
        b.put(o, (byte) v);
        b.put(o + 1, (byte) (v >> 8));
        b.put(o + 2, (byte) (v >> 16));
        b.put(o + 3, (byte) (v >> 24));
    }
}
