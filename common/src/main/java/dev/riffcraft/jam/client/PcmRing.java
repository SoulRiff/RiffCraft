package dev.riffcraft.jam.client;

/**
 * 单生产者单消费者 float 环形缓冲（无锁、零分配）。容量必须是 2 的幂。
 * 写端：{@link #write}；读端：{@link #read}/{@link #skip}/{@link #clear}。{@link #available}/{@link #free} 两端都可调。
 * 写不下的样本直接丢弃并计入 {@link #overflow()}（实时音频宁丢勿等）。
 */
public final class PcmRing {
    private final float[] data;
    private final int mask;
    /** 写位置只由写端改，读位置只由读端改；volatile 保证对方看到的数据已写完。 */
    private volatile long writePos, readPos;
    private volatile long overflow;

    public PcmRing(int capacity) {
        if (capacity <= 0 || Integer.bitCount(capacity) != 1) throw new IllegalArgumentException("capacity must be a power of two: " + capacity);
        data = new float[capacity];
        mask = capacity - 1;
    }

    public int capacity() { return data.length; }

    public int available() { return (int) (writePos - readPos); }

    public int free() { return data.length - available(); }

    /** 写端累计写入的样本数（不含丢弃的），即下一个写入样本在整条流里的下标。录音用它给每块打锚点。 */
    public long written() { return writePos; }

    /** 被丢弃的样本总数（写端累计）。 */
    public long overflow() { return overflow; }

    /** 写端：写入 src[off..off+n)，写不下的丢弃；返回实际写入数。 */
    public int write(float[] src, int off, int n) {
        long w = writePos;
        int free = data.length - (int) (w - readPos);
        int count = Math.min(n, free);
        int start = (int) (w & mask);
        int first = Math.min(count, data.length - start);
        System.arraycopy(src, off, data, start, first);
        if (count > first) System.arraycopy(src, off + first, data, 0, count - first);
        if (count < n) overflow += n - count;
        writePos = w + count;
        return count;
    }

    /** 读端：最多读 n 个到 dst[off..)；返回实际读出数。 */
    public int read(float[] dst, int off, int n) {
        long r = readPos;
        int count = Math.min(n, (int) (writePos - r));
        int start = (int) (r & mask);
        int first = Math.min(count, data.length - start);
        System.arraycopy(data, start, dst, off, first);
        if (count > first) System.arraycopy(data, 0, dst, off + first, count - first);
        readPos = r + count;
        return count;
    }

    /** 读端：丢掉最多 n 个。 */
    public void skip(int n) { readPos += Math.min(n, available()); }

    /** 读端：丢掉全部。 */
    public void clear() { readPos = writePos; }
}
