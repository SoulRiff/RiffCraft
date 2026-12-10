package dev.riffcraft.jam.song;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 音轨文件（.opus）：魔数 "RCTK" + 版本 u8(=1) + 采样起点 i32 + 帧数 i32，之后每帧 u16 长度 + 数据。全部大端。
 * 解码时严格校验：魔数、版本、长度不越界、没有多余尾巴。
 */
public record OpusTrackFile(int startSample, List<byte[]> frames) {
    public static final int VERSION = 1;
    private static final byte[] MAGIC = {'R', 'C', 'T', 'K'};

    public byte[] encode() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(MAGIC);
        out.write(VERSION);
        writeInt(out, startSample);
        writeInt(out, frames.size());
        for (byte[] f : frames) {
            if (f.length > 0xFFFF) throw new IllegalArgumentException("frame too long: " + f.length);
            out.write(f.length >>> 8);
            out.write(f.length);
            out.writeBytes(f);
        }
        return out.toByteArray();
    }

    public static OpusTrackFile decode(byte[] b) throws IOException {
        if (b.length < 13) throw new IOException("track file truncated header");
        for (int i = 0; i < 4; i++) if (b[i] != MAGIC[i]) throw new IOException("bad magic");
        if ((b[4] & 0xFF) != VERSION) throw new IOException("unsupported version " + (b[4] & 0xFF));
        int start = readInt(b, 5);
        int count = readInt(b, 9);
        // 每帧至少 2 字节长度头：用剩余字节数卡住帧数，防止恶意大数导致巨大分配
        if (count < 0 || (long) count * 2 > b.length - 13) throw new IOException("bad frame count " + count);
        List<byte[]> frames = new ArrayList<>(count);
        int pos = 13;
        for (int i = 0; i < count; i++) {
            if (pos + 2 > b.length) throw new IOException("track file truncated at frame " + i);
            int len = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
            pos += 2;
            if (pos + len > b.length) throw new IOException("track file truncated in frame " + i);
            byte[] f = new byte[len];
            System.arraycopy(b, pos, f, 0, len);
            frames.add(f);
            pos += len;
        }
        if (pos != b.length) throw new IOException("trailing bytes after last frame");
        return new OpusTrackFile(start, List.copyOf(frames));
    }

    private static void writeInt(ByteArrayOutputStream o, int v) {
        o.write(v >>> 24); o.write(v >>> 16); o.write(v >>> 8); o.write(v);
    }

    private static int readInt(byte[] b, int p) {
        return ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16) | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
    }
}
