package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.border.WorldBorder;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

/** 游戏里的 Cells：没加载的区块算"在"（不拆跨区块的整套）、也不能放东西；建筑高度外不能放。 */
class LevelCellsTest {
    static final IntegerProperty CELL = IntegerProperty.create("cell", 0, 3);

    /** 只实现 LevelCells 用到的几个方法的假世界。 */
    static LevelReader level(boolean loaded, BlockState state) {
        WorldBorder border = new WorldBorder();
        return (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(), new Class<?>[]{LevelReader.class},
                (proxy, m, args) -> switch (m.getName()) {
                    case "hasChunkAt" -> loaded;
                    case "getBlockState" -> {
                        if (!loaded) throw new AssertionError("must not read blocks in unloaded chunks");
                        yield state;
                    }
                    case "isOutsideBuildHeight" -> args[0] instanceof BlockPos p ? p.getY() < -64 || p.getY() >= 320 : false;
                    case "getWorldBorder" -> border;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }

    @Test
    void unloadedChunkCountsAsPresentButNotReplaceable() {
        var cells = new LevelCells(level(false, null), Blocks.FURNACE, FurnaceBlock.FACING, CELL);
        BlockPos p = new BlockPos(100, 64, 100);
        assertTrue(cells.isCell(p, Direction.NORTH, 2));
        assertFalse(cells.replaceable(p));
        assertFalse(cells.loaded(p));
    }

    @Test
    void loadedAirIsReplaceableAndNotACell() {
        var cells = new LevelCells(level(true, Blocks.AIR.defaultBlockState()), Blocks.FURNACE, FurnaceBlock.FACING, CELL);
        BlockPos p = new BlockPos(0, 64, 0);
        assertTrue(cells.replaceable(p));
        assertTrue(cells.loaded(p));
        assertFalse(cells.isCell(p, Direction.NORTH, 0));
        assertFalse(cells.replaceable(new BlockPos(0, 320, 0)), "above build height");
    }

    @Test
    void otherBlockIsNotACell() {
        var stone = level(true, Blocks.STONE.defaultBlockState());
        var cells = new LevelCells(stone, Blocks.FURNACE, FurnaceBlock.FACING, CELL);
        assertFalse(cells.replaceable(BlockPos.ZERO));
        assertFalse(cells.isCell(BlockPos.ZERO, Direction.NORTH, 0));
    }
}
