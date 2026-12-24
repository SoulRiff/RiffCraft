package dev.riffcraft.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

/**
 * 录音台主机与监听音箱的配对（纯函数，不碰世界）。
 * 范围：以主机为原点 x、y、z 各轴差都 ≤ {@link #RANGE}；左右是站在主机正面前面、面对它的玩家的左右
 * （右 = facing.getCounterClockWise()，和 MultiblockShape 一致）；在左右轴上偏移为 0 的音箱不算。
 * 每侧取欧氏距离最近的，同距按 (x, y, z) 字典序取小；一只音箱归离它最近的主机（同距按主机坐标字典序）。
 */
public final class SpeakerPairing {
    private SpeakerPairing() {}

    /** 配对范围：每轴差的上限（格）。 */
    public static final int RANGE = 2;

    /** 配好的左右音箱位置；某一侧没有则为 null。 */
    public record Pair(@Nullable BlockPos left, @Nullable BlockPos right) {
        public static final Pair EMPTY = new Pair(null, null);

        /** 左右都配上了。 */
        public boolean complete() { return left != null && right != null; }

        public boolean contains(BlockPos p) { return p.equals(left) || p.equals(right); }

        /** 已配上的音箱位置（0–2 个）。 */
        public List<BlockPos> positions() {
            List<BlockPos> out = new ArrayList<>(2);
            if (left != null) out.add(left);
            if (right != null) out.add(right);
            return out;
        }
    }

    /**
     * p 相对主机中心在"右"轴上的分量（格）：右为正、左为负。声像（Task 4）和配对分侧都用它。
     * 朝北的主机正面朝 -z，面对它的玩家右手边是 -x，所以 -x 一侧为正。
     */
    public static double lateral(BlockPos host, Direction facing, Vec3 p) {
        Vec3i r = facing.getCounterClockWise().getNormal();
        return (p.x - (host.getX() + 0.5)) * r.getX() + (p.z - (host.getZ() + 0.5)) * r.getZ();
    }

    /** 方块 s 在主机的哪一侧：负 = 左，正 = 右，0 = 正前方 / 正后方（不算）。整数运算，不受浮点影响。 */
    static int side(BlockPos host, Direction facing, BlockPos s) {
        Vec3i r = facing.getCounterClockWise().getNormal();
        return (s.getX() - host.getX()) * r.getX() + (s.getZ() - host.getZ()) * r.getZ();
    }

    /** s 在 host 的配对范围内（各轴差 ≤ RANGE）。 */
    public static boolean inRange(BlockPos host, BlockPos s) {
        return Math.abs(s.getX() - host.getX()) <= RANGE && Math.abs(s.getY() - host.getY()) <= RANGE
                && Math.abs(s.getZ() - host.getZ()) <= RANGE;
    }

    /** 字典序 (x, y, z)。 */
    private static int lex(BlockPos a, BlockPos b) {
        int c = Integer.compare(a.getX(), b.getX());
        if (c == 0) c = Integer.compare(a.getY(), b.getY());
        if (c == 0) c = Integer.compare(a.getZ(), b.getZ());
        return c;
    }

    private static long dist(BlockPos a, BlockPos b) { return (long) a.distSqr(b); }

    /** 从主机看，a 是否比 b 更优先（更近；同距字典序小）。 */
    private static boolean better(BlockPos host, BlockPos a, BlockPos b) {
        long da = dist(host, a), db = dist(host, b);
        return da != db ? da < db : lex(a, b) < 0;
    }

    /** 音箱 s 是否被另一台主机抢走：那台主机的范围里有它，且离它更近（同距主机坐标字典序小）。 */
    private static boolean claimedByOther(BlockPos host, BlockPos s, Collection<BlockPos> otherHosts) {
        long mine = dist(host, s);
        for (BlockPos h : otherHosts) {
            if (h.equals(host) || !inRange(h, s)) continue;
            long theirs = dist(h, s);
            if (theirs < mine || (theirs == mine && lex(h, host) < 0)) return true;
        }
        return false;
    }

    /**
     * 为 host 选左右音箱。speakers 是候选音箱（调用者只传已加载区块里的）；otherHosts 是附近别的主机，
     * 用来判断一只音箱是否更该归别的主机。
     */
    public static Pair choose(BlockPos host, Direction facing, Collection<BlockPos> speakers, Collection<BlockPos> otherHosts) {
        BlockPos left = null, right = null;
        for (BlockPos s : speakers) {
            if (s.equals(host) || !inRange(host, s)) continue;
            int side = side(host, facing, s);
            if (side == 0 || claimedByOther(host, s, otherHosts)) continue;
            if (side < 0) {
                if (left == null || better(host, s, left)) left = s.immutable();
            } else if (right == null || better(host, s, right)) {
                right = s.immutable();
            }
        }
        return new Pair(left, right);
    }

    /**
     * 把新扫出来的结果和已存的合起来：已存的某一侧音箱所在位置没加载（扫描看不到它），而且仍在范围内、仍在那一侧、
     * 不比扫到的差，就保留它（不因为区块暂时没加载而拆配对）；其余情况用扫到的。
     */
    public static Pair merge(BlockPos host, Direction facing, Pair stored, Pair chosen, Predicate<BlockPos> loaded) {
        return new Pair(keep(host, facing, stored.left(), chosen.left(), true, loaded),
                keep(host, facing, stored.right(), chosen.right(), false, loaded));
    }

    private static @Nullable BlockPos keep(BlockPos host, Direction facing, @Nullable BlockPos stored, @Nullable BlockPos chosen,
                                           boolean leftSide, Predicate<BlockPos> loaded) {
        if (stored == null || loaded.test(stored) || !inRange(host, stored)) return chosen;
        int side = side(host, facing, stored);
        if (leftSide ? side >= 0 : side <= 0) return chosen;
        if (chosen != null && !stored.equals(chosen) && !better(host, stored, chosen)) return chosen;
        return stored;
    }
}
