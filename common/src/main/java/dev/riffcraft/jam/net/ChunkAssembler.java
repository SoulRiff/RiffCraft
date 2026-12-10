package dev.riffcraft.jam.net;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 把分块到达的字节拼回完整数据（上传和下载共用）。块可以乱序到达，每个序号只收一次。
 * <p>安全：不预先按“声明的总长”分配内存——只存已经收到的块（引用数组大小受块数上限约束），
 * 累计字节一旦超过 maxTotal 立即拒绝；全部到齐后才拼接并校验 sha256。
 * 一旦返回 REJECTED，本对象作废，之后的 accept 一律拒绝。非线程安全，调用方在主线程用。
 */
public final class ChunkAssembler {
    public static final int DEFAULT_MAX_CHUNK = 30720;
    /** 块数硬上限：即便 maxTotal 很大，也不会为超过它的块数组分配内存。 */
    public static final int MAX_CHUNKS = 65536;

    public enum Kind { OK, DONE, REJECTED }

    public record Result(Kind kind, String reason) {
        static final Result OK = new Result(Kind.OK, "");
        static final Result DONE = new Result(Kind.DONE, "");
        static Result rejected(String why) { return new Result(Kind.REJECTED, why); }
        public boolean rejected() { return kind == Kind.REJECTED; }
    }

    private final int maxTotal;
    private final int maxChunk;
    private final String sha256;
    private final int expectedTotal;      // < 0 = 不校验
    private final byte[][] chunks;
    private int received;
    private long total;
    private boolean dead;
    private byte[] result;

    public ChunkAssembler(int maxTotal, String sha256, int count) {
        this(maxTotal, DEFAULT_MAX_CHUNK, sha256, count);
    }

    public ChunkAssembler(int maxTotal, int maxChunk, String sha256, int count) {
        this(maxTotal, maxChunk, sha256, count, -1);
    }

    /** expectedTotal ≥ 0 时，拼完的总字节必须恰好等于它（对应包里声明的 totalBytes）。 */
    public ChunkAssembler(int maxTotal, int maxChunk, String sha256, int count, int expectedTotal) {
        if (maxTotal < 1 || maxChunk < 1) throw new IllegalArgumentException("limits");
        if (count < 1 || count > MAX_CHUNKS || count > maxTotal) throw new IllegalArgumentException("chunk count " + count);
        if (expectedTotal > maxTotal) throw new IllegalArgumentException("expected total " + expectedTotal);
        this.maxTotal = maxTotal;
        this.maxChunk = maxChunk;
        this.sha256 = sha256 == null ? "" : sha256;
        this.expectedTotal = expectedTotal;
        this.chunks = new byte[count][];
    }

    /** data 的所有权转给本对象，调用方之后不要再改它。 */
    public Result accept(int index, byte[] data) {
        if (dead || result != null) return Result.rejected("finished");
        if (data == null || data.length < 1) return fail("empty chunk");
        if (data.length > maxChunk) return fail("chunk too large: " + data.length);
        if (index < 0 || index >= chunks.length) return fail("index out of range: " + index);
        if (chunks[index] != null) return fail("duplicate index: " + index);
        total += data.length;
        if (total > maxTotal) return fail("total over limit " + maxTotal);
        if (expectedTotal >= 0 && total > expectedTotal) return fail("total over declared " + expectedTotal);
        chunks[index] = data;   // 不再拷贝：调用方交出所有权（包的 data() 访问器本身已经是拷贝）
        if (++received < chunks.length) return Result.OK;
        if (expectedTotal >= 0 && total != expectedTotal) return fail("total " + total + " != declared " + expectedTotal);
        byte[] all = new byte[(int) total];
        int off = 0;
        for (byte[] c : chunks) { System.arraycopy(c, 0, all, off, c.length); off += c.length; }
        if (!sha256Hex(all).equalsIgnoreCase(sha256)) return fail("sha256 mismatch");
        result = all;
        return Result.DONE;
    }

    /** 仅在 accept 返回 DONE 之后可用。 */
    public byte[] result() {
        if (result == null) throw new IllegalStateException("not complete");
        return result;
    }

    public int received() { return received; }
    public int count() { return chunks.length; }

    private Result fail(String why) {
        dead = true;
        return Result.rejected(why);
    }

    public static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
