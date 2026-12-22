package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;

import java.util.ArrayList;
import java.util.List;

/**
 * 多方块的格子表。局部坐标 (右, 上, 后)：
 * "右" = 站在正面看过去观众的右手边 = {@code facing.getCounterClockWise()}，"后" = {@code facing.getOpposite()}。
 * 格 0 是主格（放置时点中的那一格，带方块实体）。与 tools/models/gear.py 的 SHAPES 一致。
 */
public record MultiblockShape(List<Vec3i> cells) {
    /** 录音台主机：单格（设备改版后只剩 4 轨机主机，音箱是另外的方块）。 */
    public static final MultiblockShape DESK = of(new Vec3i(0, 0, 0));
    /** 唱机：单格，只剩唱机本体，不再带 Hi-Fi 柜。 */
    public static final MultiblockShape RECORD_PLAYER = of(new Vec3i(0, 0, 0));
    /** 刻录机：2 宽 × 1 高（电子机架 + 刻纹车床，不再带机柜）。 */
    public static final MultiblockShape BURNER = of(new Vec3i(0, 0, 0), new Vec3i(1, 0, 0));

    // 设备改版之前的三个形状：只给老存档迁移用（见 MultiblockRules#staleCells / #trimLegacy），不要拿来放置。
    /** 改版前的录音台：2 宽 × 2 高。 */
    public static final MultiblockShape LEGACY_DESK = of(new Vec3i(0, 0, 0), new Vec3i(1, 0, 0), new Vec3i(0, 1, 0), new Vec3i(1, 1, 0));
    /** 改版前的唱机：Hi-Fi 柜（主格）+ 上面的唱机本体。 */
    public static final MultiblockShape LEGACY_RECORD_PLAYER = of(new Vec3i(0, 0, 0), new Vec3i(0, 1, 0));
    /** 改版前的刻录机：2 宽机柜 + 台面以上的车床部件。 */
    public static final MultiblockShape LEGACY_BURNER = of(new Vec3i(0, 0, 0), new Vec3i(1, 0, 0), new Vec3i(0, 1, 0), new Vec3i(1, 1, 0));

    public MultiblockShape {
        if (cells.isEmpty() || !cells.get(0).equals(Vec3i.ZERO)) throw new IllegalArgumentException("cell 0 must be (0,0,0)");
        cells = List.copyOf(cells);
    }

    public static MultiblockShape of(Vec3i... cells) { return new MultiblockShape(List.of(cells)); }

    public int size() { return cells.size(); }

    /** 主格在 main、正面朝 facing 时，第 i 格的世界坐标。 */
    public BlockPos cellPos(BlockPos main, Direction facing, int i) {
        Vec3i c = cells.get(i);
        return main.relative(facing.getCounterClockWise(), c.getX()).above(c.getY()).relative(facing.getOpposite(), c.getZ());
    }

    /** cellPos 的逆运算：第 i 格在 cell 时主格在哪。 */
    public BlockPos mainOf(BlockPos cell, Direction facing, int i) {
        Vec3i c = cells.get(i);
        return cell.relative(facing.getCounterClockWise(), -c.getX()).below(c.getY()).relative(facing.getOpposite(), -c.getZ());
    }

    /** 全部格子的世界坐标，按格号顺序。 */
    public List<BlockPos> all(BlockPos main, Direction facing) {
        List<BlockPos> out = new ArrayList<>(size());
        for (int i = 0; i < size(); i++) out.add(cellPos(main, facing, i));
        return out;
    }
}
