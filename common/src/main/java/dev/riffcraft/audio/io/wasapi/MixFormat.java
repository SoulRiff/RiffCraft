package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Pointer;

import java.util.Arrays;
import java.util.Optional;

/**
 * GetMixFormat / IsFormatSupported(closest) / GetCurrentSharedModeEnginePeriod 返回的 WAVEFORMATEX* 解析结果。
 * 支持普通 WAVEFORMATEX（tag 1 = PCM，3 = IEEE float）与 WAVEFORMATEXTENSIBLE（tag 0xFFFE，cbSize ≥ 22）。
 *
 * @param raw 原始字节（18 或 40 字节），可用 {@link WaveFormatExtensible#fromBytes} 原样传回给 COM
 */
public record MixFormat(int tag, int channels, int rate, int blockAlign, int containerBits, int validBits,
                        int channelMask, boolean isFloat, boolean isPcm, boolean extensible, byte[] raw) {

    /** 从原生内存读：先读 18 字节头，EXTENSIBLE 再读满 40 字节。不释放内存（见 {@link WasapiNative#readMixFormatAndFree}）。 */
    public static MixFormat read(Pointer p) {
        byte[] head = p.getByteArray(0, WaveFormatExtensible.WAVEFORMATEX_SIZE);
        int tag = u16(head, 0);
        if (tag == WasapiIds.WAVE_FORMAT_EXTENSIBLE && u16(head, 16) >= WaveFormatExtensible.EXTENSIBLE_CB_SIZE)
            return parse(p.getByteArray(0, WaveFormatExtensible.SIZE));
        return parse(head);
    }

    public static MixFormat parse(byte[] b) {
        if (b.length < WaveFormatExtensible.WAVEFORMATEX_SIZE) throw new IllegalArgumentException("WAVEFORMATEX < 18 bytes");
        int tag = u16(b, 0);
        int ch = u16(b, 2);
        int rate = s32(b, 4);
        int align = u16(b, 12);
        int bits = u16(b, 14);
        int cb = u16(b, 16);
        if (tag == WasapiIds.WAVE_FORMAT_EXTENSIBLE) {
            if (cb < WaveFormatExtensible.EXTENSIBLE_CB_SIZE || b.length < WaveFormatExtensible.SIZE)
                throw new IllegalArgumentException("WAVE_FORMAT_EXTENSIBLE with cbSize " + cb);
            int valid = u16(b, 18);
            if (valid == 0) valid = bits; // 0 = 与容器相同
            int mask = s32(b, 20);
            byte[] sub = Arrays.copyOfRange(b, 24, 40);
            boolean fl = Arrays.equals(sub, WasapiIds.guidBytes(WasapiIds.KSDATAFORMAT_SUBTYPE_IEEE_FLOAT));
            boolean pcm = Arrays.equals(sub, WasapiIds.guidBytes(WasapiIds.KSDATAFORMAT_SUBTYPE_PCM));
            return new MixFormat(tag, ch, rate, align, bits, valid, mask, fl, pcm, true, Arrays.copyOf(b, WaveFormatExtensible.SIZE));
        }
        return new MixFormat(tag, ch, rate, align, bits, bits, 0, tag == WasapiIds.WAVE_FORMAT_IEEE_FLOAT,
                tag == WasapiIds.WAVE_FORMAT_PCM, false, Arrays.copyOf(b, WaveFormatExtensible.WAVEFORMATEX_SIZE));
    }

    /** 映射到内部格式；不认识的组合（如 float64、8 位、20-in-24）返回 empty。 */
    public Optional<WasapiFormat.Format> toFormat() {
        WasapiFormat.Kind k = null;
        if (isFloat && containerBits == 32 && validBits == 32) k = WasapiFormat.Kind.FLOAT32;
        else if (isPcm) {
            if (containerBits == 32 && validBits == 32) k = WasapiFormat.Kind.INT32;
            else if (containerBits == 32 && validBits == 24) k = WasapiFormat.Kind.INT24_IN_32;
            else if (containerBits == 24 && validBits == 24) k = WasapiFormat.Kind.INT24;
            else if (containerBits == 16 && validBits == 16) k = WasapiFormat.Kind.INT16;
        }
        if (k == null || channels <= 0 || rate <= 0) return Optional.empty();
        return Optional.of(WasapiFormat.of(k, rate, channels));
    }

    @Override public String toString() {
        return (isFloat ? "float" : isPcm ? "pcm" : "tag" + tag) + containerBits + (validBits != containerBits ? "(" + validBits + ")" : "")
                + " " + channels + "ch " + rate + "Hz" + (extensible ? " mask=0x" + Integer.toHexString(channelMask) : "");
    }

    private static int u16(byte[] b, int o) { return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8); }

    private static int s32(byte[] b, int o) { return u16(b, o) | (u16(b, o + 2) << 16); }
}
