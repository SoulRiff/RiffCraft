package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/**
 * 游戏里的 {@link Cells}：包一层 LevelReader。
 * 没加载的区块里的格子算"在"——2×2 的整套可能跨区块边界，邻格的区块还没加载时不能把整套拆掉；
 * 但也不能往没加载的区块里放东西，所以那里不算"可替换"。建筑高度外、世界边界外也不可替换。
 */
public final class LevelCells implements Cells {
    private final LevelReader level;
    private final Block block;
    private final DirectionProperty facing;
    private final IntegerProperty cell;

    public LevelCells(LevelReader level, Block block, DirectionProperty facing, IntegerProperty cell) {
        this.level = level;
        this.block = block;
        this.facing = facing;
        this.cell = cell;
    }

    @Override
    @SuppressWarnings("deprecation")
    public boolean loaded(BlockPos p) { return level.hasChunkAt(p); }

    @Override
    public boolean replaceable(BlockPos p) {
        if (level.isOutsideBuildHeight(p) || !level.getWorldBorder().isWithinBounds(p) || !loaded(p)) return false;
        return level.getBlockState(p).canBeReplaced();
    }

    @Override
    public boolean isCell(BlockPos p, Direction f, int i) {
        if (!loaded(p)) return true;
        BlockState s = level.getBlockState(p);
        return s.is(block) && s.hasProperty(facing) && s.hasProperty(cell)
                && s.getValue(facing) == f && s.getValue(cell) == i;
    }
}
