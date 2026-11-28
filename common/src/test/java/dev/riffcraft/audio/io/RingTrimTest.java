package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RingTrimTest {
    @Test
    void largeInputBurstIsNotTrimmed() {
        // 输入设备 I/O 512 帧、输出 64 帧：一次进来 512 帧是正常的，不能丢
        assertEquals(0, RingTrim.framesToDrop(512, 64, 512, 64));
    }

    @Test
    void backlogBeyondTwoIoBuffersIsTrimmedToOne() {
        assertEquals(1200 - (512 + 64), RingTrim.framesToDrop(1200, 64, 512, 64));
    }

    @Test
    void equalSizes() {
        assertEquals(0, RingTrim.framesToDrop(300, 128, 128, 128));
        assertEquals(400 - (128 + 128), RingTrim.framesToDrop(400, 128, 128, 128));
    }
}
