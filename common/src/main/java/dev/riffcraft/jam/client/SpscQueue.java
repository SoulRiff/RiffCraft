package dev.riffcraft.jam.client;

/** 有界单生产者单消费者队列（无锁）。满了 offer 返回 false。容量必须是 2 的幂。 */
final class SpscQueue<T> {
    private final Object[] items;
    private final int mask;
    private volatile long head, tail;   // head：读端；tail：写端

    SpscQueue(int capacity) {
        if (capacity <= 0 || Integer.bitCount(capacity) != 1) throw new IllegalArgumentException("capacity must be a power of two");
        items = new Object[capacity];
        mask = capacity - 1;
    }

    boolean offer(T v) {
        long t = tail;
        if (t - head >= items.length) return false;
        items[(int) (t & mask)] = v;
        tail = t + 1;
        return true;
    }

    @SuppressWarnings("unchecked")
    T poll() {
        long h = head;
        if (h >= tail) return null;
        int i = (int) (h & mask);
        T v = (T) items[i];
        items[i] = null;
        head = h + 1;
        return v;
    }
}
