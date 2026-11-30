package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Structure;

/**
 * mmreg.h / ksmedia.h 的 WAVEFORMATEXTENSIBLE（字节紧排，40 字节）：
 * <pre>
 *  0 WORD  wFormatTag        (WAVE_FORMAT_EXTENSIBLE 0xFFFE)
 *  2 WORD  nChannels
 *  4 DWORD nSamplesPerSec
 *  8 DWORD nAvgBytesPerSec
 * 12 WORD  nBlockAlign
 * 14 WORD  wBitsPerSample    (容器位数)
 * 16 WORD  cbSize            (22)
 * 18 WORD  Samples.wValidBitsPerSample
 * 20 DWORD dwChannelMask
 * 24 GUID  SubFormat         (16 字节)
 * </pre>
 * 只构造 Structure 不加载 Windows 库（JNA 只用本机 libjnidispatch 计算布局）。
 */
@Structure.FieldOrder({"wFormatTag", "nChannels", "nSamplesPerSec", "nAvgBytesPerSec", "nBlockAlign",
        "wBitsPerSample", "cbSize", "wValidBitsPerSample", "dwChannelMask", "subFormat"})
public final class WaveFormatExtensible extends Structure {
    public static final int SIZE = 40;
    public static final int WAVEFORMATEX_SIZE = 18;
    public static final int EXTENSIBLE_CB_SIZE = 22;

    public short wFormatTag;
    public short nChannels;
    public int nSamplesPerSec;
    public int nAvgBytesPerSec;
    public short nBlockAlign;
    public short wBitsPerSample;
    public short cbSize;
    public short wValidBitsPerSample;
    public int dwChannelMask;
    public byte[] subFormat = new byte[16];

    public WaveFormatExtensible() {
        super(ALIGN_NONE);
    }

    public int offsetOf(String field) { return fieldOffset(field); }

    /** 由内部格式构造（已 write 到原生内存，可直接传 getPointer()）。 */
    public static WaveFormatExtensible of(WasapiFormat.Format f) {
        WaveFormatExtensible w = new WaveFormatExtensible();
        int block = f.containerBytes() * f.channels();
        w.wFormatTag = (short) WasapiIds.WAVE_FORMAT_EXTENSIBLE;
        w.nChannels = (short) f.channels();
        w.nSamplesPerSec = f.rate();
        w.nAvgBytesPerSec = f.rate() * block;
        w.nBlockAlign = (short) block;
        w.wBitsPerSample = (short) (f.containerBytes() * 8);
        w.cbSize = EXTENSIBLE_CB_SIZE;
        w.wValidBitsPerSample = (short) f.validBits();
        w.dwChannelMask = f.channelMask();
        w.subFormat = WasapiIds.guidBytes(f.isFloat() ? WasapiIds.KSDATAFORMAT_SUBTYPE_IEEE_FLOAT : WasapiIds.KSDATAFORMAT_SUBTYPE_PCM);
        w.write();
        return w;
    }

    /** 原样装入一段 WAVEFORMATEX(TENSIBLE) 字节（≤ 40；例如 GetMixFormat 拿到的原始格式），已 write。 */
    public static WaveFormatExtensible fromBytes(byte[] raw) {
        if (raw.length > SIZE) throw new IllegalArgumentException("format blob > 40 bytes: " + raw.length);
        WaveFormatExtensible w = new WaveFormatExtensible();
        w.getPointer().clear(SIZE);
        w.getPointer().write(0, raw, 0, raw.length);
        w.read();
        return w;
    }

    /** 当前字段写入原生内存后的 40 字节。 */
    public byte[] bytes() {
        write();
        return getPointer().getByteArray(0, SIZE);
    }

    /** 纯 Java 编码（不碰 JNA），与 {@link #of} 的结果逐字节相同；测试用作对照。 */
    public static byte[] encode(WasapiFormat.Format f) {
        byte[] b = new byte[SIZE];
        int block = f.containerBytes() * f.channels();
        le16(b, 0, WasapiIds.WAVE_FORMAT_EXTENSIBLE);
        le16(b, 2, f.channels());
        le32(b, 4, f.rate());
        le32(b, 8, f.rate() * block);
        le16(b, 12, block);
        le16(b, 14, f.containerBytes() * 8);
        le16(b, 16, EXTENSIBLE_CB_SIZE);
        le16(b, 18, f.validBits());
        le32(b, 20, f.channelMask());
        System.arraycopy(WasapiIds.guidBytes(f.isFloat() ? WasapiIds.KSDATAFORMAT_SUBTYPE_IEEE_FLOAT : WasapiIds.KSDATAFORMAT_SUBTYPE_PCM), 0, b, 24, 16);
        return b;
    }

    private static void le16(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); }

    private static void le32(byte[] b, int o, int v) { le16(b, o, v); le16(b, o + 2, v >> 16); }
}
