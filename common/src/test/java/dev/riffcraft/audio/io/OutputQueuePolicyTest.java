package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OutputQueuePolicyTest {
    @Test
    void windows480_targetsUpdatePlusBlock_dropsOnlyWithAPeriodOfHeadroom() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(480, 128);
        assertEquals(5, p.targetBlocks());          // ceil((480+128)/128) = 640 frames
        assertEquals(14, p.maxBlocks());            // target + 2 * ceil(480/128) + 1
        assertEquals(5, p.trimAbove());             // whole window never dipped below target → backlog
        assertFalse(p.shouldDrop(13));
        assertTrue(p.shouldDrop(14));
        assertTrue(p.buffersNeeded() >= p.maxBlocks() + (p.grownCeiling() - p.targetBlocks()));
    }

    @Test
    void windows1024() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(1024, 128);
        assertEquals(9, p.targetBlocks());
        assertEquals(26, p.maxBlocks());
        assertEquals(17, p.grownCeiling());
    }

    @Test
    void macLike128_staysSmall() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(128, 128);
        assertEquals(2, p.targetBlocks());
        assertEquals(5, p.maxBlocks());
        assertEquals(3, p.grownCeiling());
    }

    @Test
    void updateFramesFromRefresh() {
        assertEquals(480, OutputQueuePolicy.updateFrames(48000, 100, 128));
        assertEquals(1044, OutputQueuePolicy.updateFrames(48000, 46, 128));   // update 1024 reports refresh 48000/1024 = 46 → round up, never under
        assertEquals(128, OutputQueuePolicy.updateFrames(48000, 375, 128));
        assertEquals(128, OutputQueuePolicy.updateFrames(0, 0, 128));         // query failed → assume block-sized
        assertEquals(1067, OutputQueuePolicy.updateFrames(48000, 45, 128));   // Mac probe: device at 44100 Hz, refresh 45 → 22.2 ms in our 48 kHz frames
    }

    @Test
    void needsRestart_waitsForTarget() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(480, 128);
        assertFalse(p.needsRestart(false, 4));
        assertTrue(p.needsRestart(false, 5));
        assertFalse(p.needsRestart(true, 5));
    }

    @Test
    void afterUnderrun_growsUpToCeiling() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(480, 128);
        OutputQueuePolicy g = p;
        for (int i = 0; i < 20; i++) g = g.afterUnderrun();
        assertEquals(p.grownCeiling(), g.targetBlocks());
        assertEquals(p.maxBlocks() + (p.grownCeiling() - p.targetBlocks()), g.maxBlocks());
        assertTrue(g.buffersNeeded() >= g.maxBlocks());
        assertEquals(p.buffersNeeded(), g.buffersNeeded());   // 打开时分配的数量够用到长满
    }

    @Test
    void absurdUpdateIsClampedTo4096() {
        assertEquals(OutputQueuePolicy.MAX_UPDATE_FRAMES, 4096);
        assertEquals(4096, OutputQueuePolicy.updateFrames(48000, 1, 128));   // refresh=1 Hz → 48000 帧，夹到 4096
        assertEquals(OutputQueuePolicy.forDevice(4096, 128), OutputQueuePolicy.forDevice(100_000, 128));
        assertTrue(OutputQueuePolicy.clampWarned());
        assertEquals(1022, OutputQueuePolicy.updateFrames(48000, 47, 128));   // 正常值不受影响
    }
}
