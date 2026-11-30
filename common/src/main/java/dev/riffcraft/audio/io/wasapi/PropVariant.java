package dev.riffcraft.audio.io.wasapi;

import com.sun.jna.Pointer;

/**
 * propidl.h PROPVARIANT 的最小布局：VARTYPE vt（偏移 0，WORD）+ 3 个保留 WORD，联合体从偏移 8 开始。
 * 64 位下总长 24 字节（联合体最大成员 16 字节，如 DECIMAL 覆盖整体 / BLOB {ULONG, BYTE*}），32 位下 16 字节。
 * FriendlyName 是 VT_LPWSTR：偏移 8 处是 wchar_t*。读完必须 PropVariantClear。
 */
public final class PropVariant {
    private PropVariant() {}

    public static final int SIZE_64 = 24;
    public static final int SIZE_32 = 16;
    public static final int VT_OFFSET = 0;
    public static final int VALUE_OFFSET = 8;
    public static final int VT_EMPTY = 0;
    public static final int VT_LPWSTR = 31;

    /**
     * 读以 NUL 结尾的 UTF-16LE 字符串（Windows wchar_t）。不用 {@code Pointer.getWideString}：
     * 它按本机 wchar_t 宽度读，Mac/Linux 上是 4 字节，测试会读错。
     *
     * @param maxChars 最长字符数（不含 NUL）；前 maxChars+1 个单元里找不到 NUL 返回 null（失败），不返回截断串
     */
    public static String readUtf16z(Pointer p, int maxChars) {
        if (p == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i <= maxChars; i++) {
            char c = (char) (p.getShort(2L * i) & 0xffff); // 小端主机（x86/ARM）上即 UTF-16LE
            if (c == 0) return sb.toString();
            sb.append(c);
        }
        return null;
    }
}
