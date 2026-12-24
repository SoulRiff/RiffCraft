package dev.riffcraft.jam.song;

import dev.riffcraft.block.DeskRec;
import dev.riffcraft.block.RecordPlayerBlock;
import dev.riffcraft.block.RecordingDeskBlock;
import dev.riffcraft.testsupport.TestBlocks;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 真正的换灯（服务器里装的 LampSink）认哪些方块：录音台主格（playing + rec）、唱机主格（只有 playing，rec 忽略）；
 * 别的方块、非主格都不认（返回 null = 没写成，服务下一 tick 再试）。认不出唱机时 pushLamps 会每 tick 重试。
 */
class LampStateTest {
    static final RecordingDeskBlock DESK = TestBlocks.block(() -> new RecordingDeskBlock(BlockBehaviour.Properties.of()));
    static final RecordPlayerBlock PLAYER = TestBlocks.block(() -> new RecordPlayerBlock(BlockBehaviour.Properties.of()));

    @Test
    void recordPlayerMainCellTakesPlaying() {
        BlockState st = PLAYER.defaultBlockState();
        BlockState on = SongService.lampState(st, true, DeskRec.OFF);
        assertNotNull(on, "the record player main cell is a lamp target");
        assertTrue(on.getValue(RecordPlayerBlock.PLAYING));
        BlockState off = SongService.lampState(on, false, DeskRec.RECORDING);
        assertNotNull(off);
        assertFalse(off.getValue(RecordPlayerBlock.PLAYING), "rec is ignored on a record player");
        assertSame(st, SongService.lampState(st, false, DeskRec.OFF), "unchanged value: same state, no setBlock");
    }

    @Test
    void upperCellAndOtherBlocksAreNotTargets() {
        assertNull(SongService.lampState(PLAYER.defaultBlockState().setValue(RecordPlayerBlock.CELL, 1), true, DeskRec.OFF));
        assertNull(SongService.lampState(Blocks.STONE.defaultBlockState(), true, DeskRec.OFF));
        assertNull(SongService.lampState(DESK.defaultBlockState().setValue(RecordingDeskBlock.CELL, 2), true, DeskRec.OFF));
    }

    @Test
    void deskMainCellTakesBoth() {
        BlockState on = SongService.lampState(DESK.defaultBlockState(), true, DeskRec.UPLOADING);
        assertNotNull(on);
        assertTrue(on.getValue(RecordingDeskBlock.PLAYING));
        assertEquals(DeskRec.UPLOADING, on.getValue(RecordingDeskBlock.REC));
    }
}
