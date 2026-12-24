package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** 规则看世界的窗口：测试用假实现，游戏里是 {@link LevelCells}。 */
public interface Cells {
    /** 这一格能放下多方块的一格（空气、草之类）。 */
    boolean replaceable(BlockPos p);

    /** 这一格所在的区块已加载（没加载的地方不能排 tick）。 */
    boolean loaded(BlockPos p);

    /** 这一格是同一种多方块、朝向 facing、格号 i。没加载的格子算"在"。 */
    boolean isCell(BlockPos p, Direction facing, int i);
}
