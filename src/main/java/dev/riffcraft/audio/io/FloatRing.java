package dev.riffcraft.audio.io;

/**
 * 单生产者单消费者 float 环形缓冲（无锁）：CoreAudio 输入回调写，输出回调读。
 * skip/clear 只能由消费者线程调用。
 */
public final class FloatRing {
    private final float[] data;
    private volatile long writePos, readPos;

    public FloatRing(int capacity) {
        data = new float[capacity];
    }

    public int available() {
        return (int) (writePos - readPos);
    }

    public int write(float[] src, int n) {
        long w = writePos;
        int free = data.length - (int) (w - readPos);
        int count = Math.min(n, free);
        for (int i = 0; i < count; i++) data[(int) ((w + i) % data.length)] = src[i];
        writePos = w + count;
        return count;
    }

    public int read(float[] dst, int n) {
        long r = readPos;
        int count = Math.min(n, (int) (writePos - r));
        for (int i = 0; i < count; i++) dst[i] = data[(int) ((r + i) % data.length)];
        readPos = r + count;
        return count;
    }

    public void skip(int n) {
        readPos += Math.min(n, available());
    }

    public void clear() {
        readPos = writePos;
    }
}
