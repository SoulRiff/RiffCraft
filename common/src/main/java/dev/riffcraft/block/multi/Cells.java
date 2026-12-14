package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** 规则看世界的窗口：测试用假实现，游戏里是 {@link LevelCells}。 */
public interface Cells {
    /** 这一格能放下多方块的一格（空气、草之类）。 */
    boolean replaceable(BlockPos p);

    /** 这一格是同一种多方块、朝向 facing、格号 i。 */
    boolean isCell(BlockPos p, Direction facing, int i);
}
