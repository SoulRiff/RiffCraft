package dev.riffcraft.test;

/**
 * 单生产者单消费者的定长事件环（每条事件 {@code width} 个 long）。生产者（音频线程）只做数组写 + 一次 volatile 写，
 * 不分配、不加锁；满了就丢并计数。消费者（日志线程）用 {@link #poll} 拷出来。
 */
public final class EventRing {
    private final long[] data;
    private final int width, capacity;
    private volatile long head, tail;   // head 只由生产者写，tail 只由消费者写
    private volatile long dropped;

    public EventRing(int capacity, int width) {
        this.capacity = capacity;
        this.width = width;
        this.data = new long[capacity * width];
    }

    public int width() { return width; }

    public long dropped() { return dropped; }

    /** 生产者：写一条（多余的字段忽略，不足的补 0）。 */
    public boolean put(long a, long b, long c, long d, long e, long f) {
        long h = head;
        if (h - tail >= capacity) { dropped++; return false; }
        int o = (int) (h % capacity) * width;
        if (width > 0) data[o] = a;
        if (width > 1) data[o + 1] = b;
        if (width > 2) data[o + 2] = c;
        if (width > 3) data[o + 3] = d;
        if (width > 4) data[o + 4] = e;
        if (width > 5) data[o + 5] = f;
        head = h + 1;
        return true;
    }

    /** 消费者：取一条到 out（长度 ≥ width）；空返回 false。 */
    public boolean poll(long[] out) {
        long t = tail;
        if (t == head) return false;
        System.arraycopy(data, (int) (t % capacity) * width, out, 0, width);
        tail = t + 1;
        return true;
    }
}
