package dev.riffcraft.block;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.EnumMap;
import java.util.Map;

/**
 * 所有模型都按“正面朝北”设计（与原版熔炉一致），这里负责旋转碰撞箱和换算点击坐标。
 */
public final class Shapes {
    private Shapes() {}

    /** 以像素（0-16）给出朝北时的盒子，返回四个朝向的形状。 */
    public static Map<Direction, VoxelShape> horizontal(double[]... boxes) {
        Map<Direction, VoxelShape> map = new EnumMap<>(Direction.class);
        for (Direction d : Direction.Plane.HORIZONTAL) {
            VoxelShape shape = net.minecraft.world.phys.shapes.Shapes.empty();
            for (double[] b : boxes) {
                double x1 = b[0], y1 = b[1], z1 = b[2], x2 = b[3], y2 = b[4], z2 = b[5];
                double[] r = switch (d) {
                    case EAST -> new double[]{16 - z2, y1, x1, 16 - z1, y2, x2};
                    case SOUTH -> new double[]{16 - x2, y1, 16 - z2, 16 - x1, y2, 16 - z1};
                    case WEST -> new double[]{z1, y1, 16 - x2, z2, y2, 16 - x1};
                    default -> b;
                };
                shape = net.minecraft.world.phys.shapes.Shapes.or(shape, Block.box(r[0], r[1], r[2], r[3], r[4], r[5]));
            }
            map.put(d, shape.optimize());
        }
        return map;
    }

    /** 把方块内的世界坐标 (0-1) 换算成“朝北模型”坐标，返回 {x, z}。 */
    public static double[] toLocal(Direction facing, double wx, double wz) {
        return switch (facing) {
            case EAST -> new double[]{wz, 1 - wx};
            case SOUTH -> new double[]{1 - wx, 1 - wz};
            case WEST -> new double[]{1 - wz, wx};
            default -> new double[]{wx, wz};
        };
    }

    /** toLocal 的逆运算：朝北模型坐标 (0-1) → 方块内世界坐标，返回 {x, z}。 */
    public static double[] toWorld(Direction facing, double lx, double lz) {
        return switch (facing) {
            case EAST -> new double[]{1 - lz, lx};
            case SOUTH -> new double[]{1 - lx, 1 - lz};
            case WEST -> new double[]{lz, 1 - lx};
            default -> new double[]{lx, lz};
        };
    }

    /** 方块状态 y 旋转角度（与 blockstate json 一致）。 */
    public static int yRot(Direction facing) {
        return switch (facing) {
            case EAST -> 90;
            case SOUTH -> 180;
            case WEST -> 270;
            default -> 0;
        };
    }
}
