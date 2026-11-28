package dev.riffcraft.signal;

/** 效果器板尺寸：槽位数、占几格宽。 */
public enum BoardSize {
    SMALL(3, 1), MEDIUM(6, 2), LARGE(10, 3);

    private final int slots, width;

    BoardSize(int slots, int width) {
        this.slots = slots;
        this.width = width;
    }

    public int slotCount() { return slots; }
    public int width() { return width; }
}
