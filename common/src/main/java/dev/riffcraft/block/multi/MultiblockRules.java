package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 多方块的全部规则（纯逻辑）：放置、相邻格变化、主格检查、玩家拆除。{@link MultiblockBlock} 只负责调用和读写世界。
 * 掉落只有一个来源：主格的战利品表（cell=0 条件）或玩家拆非主格时从主格掉一次，保证整套恰好掉 1 个物品。
 */
public final class MultiblockRules {
    private MultiblockRules() {}

    /** 所有格子（包括主格）都可替换才能放。 */
    public static boolean canPlace(Cells w, MultiblockShape s, BlockPos main, Direction f) {
        for (int i = 0; i < s.size(); i++) if (!w.replaceable(s.cellPos(main, f, i))) return false;
        return true;
    }

    public enum Sibling { KEEP, REMOVE_SELF, CHECK_MAIN }

    /**
     * 第 i 格（在 self）的邻居变了：非主格发现主格不在 → 自己变空气；主格发现任一格不在 → 排一次主格检查；
     * 非主格发现别的非主格不在 → 不动（等主格处理）。
     */
    public static Sibling siblingChanged(Cells w, MultiblockShape s, BlockPos self, Direction f, int i) {
        BlockPos main = s.mainOf(self, f, i);
        if (i != 0) return w.isCell(main, f, 0) ? Sibling.KEEP : Sibling.REMOVE_SELF;
        return complete(w, s, main, f) ? Sibling.KEEP : Sibling.CHECK_MAIN;
    }

    /**
     * other 是不是同一套里除 self 以外的格子。2×2 的对角格和主格不相邻，它没了只有相邻的非主格收得到通知，
     * 这时由那个非主格替主格排检查（{@link MultiblockBlock#updateShape}）。
     */
    public static boolean isSibling(MultiblockShape s, BlockPos self, Direction f, int i, BlockPos other) {
        if (other.equals(self)) return false;
        BlockPos main = s.mainOf(self, f, i);
        for (int j = 0; j < s.size(); j++) if (s.cellPos(main, f, j).equals(other)) return true;
        return false;
    }

    /**
     * 非主格看到兄弟格（other）变了时，要替哪个主格排检查：只在 self 是非主格、other 是兄弟格、主格所在区块已加载时给出主格。
     * 主格没加载就不排（原版会报"Trying to schedule tick in not loaded position"并丢掉）；那时缺格的情况等主格那边自己发现
     * （F14 的固有限制，记在 jam-j3-deferred）。
     */
    public static Optional<BlockPos> mainCheckFor(Cells w, MultiblockShape s, BlockPos self, Direction f, int i, BlockPos other) {
        if (i == 0 || !isSibling(s, self, f, i, other)) return Optional.empty();
        BlockPos main = s.mainOf(self, f, i);
        return w.loaded(main) ? Optional.of(main) : Optional.empty();
    }

    public enum MainCheck { OK, DESTROY, FILL, KEEP_LONE }

    /**
     * 主格检查：完整 → OK；不完整的旧方块（legacy，例如 J2 的单格录音台）→ 缺的格都能放就 FILL，否则 KEEP_LONE（保持只有主格）；
     * 不完整的新方块 → DESTROY（整体拆掉，主格按战利品表掉 1 个）。
     */
    public static MainCheck mainCheck(Cells w, MultiblockShape s, BlockPos main, Direction f, boolean legacy) {
        if (complete(w, s, main, f)) return MainCheck.OK;
        if (!legacy) return MainCheck.DESTROY;
        for (int i = 1; i < s.size(); i++) {
            BlockPos p = s.cellPos(main, f, i);
            if (!w.isCell(p, f, i) && !w.replaceable(p)) return MainCheck.KEEP_LONE;
        }
        return MainCheck.FILL;
    }

    /** 主格检查的世界写入（游戏里是 MultiblockBlock 绑在 ServerLevel 上的实现，测试用假的）。 */
    public interface Actions {
        /** FILL：在 p 放第 cell 格。 */
        void place(BlockPos p, int cell);

        /** DESTROY：destroyBlock(主格, true)，主格按战利品表掉 1 个。 */
        void destroyMain();

        /** 旧方块的整套刚补完（或本来就完整）：子类可以记下"已是整套"。 */
        void filled();

        /** 旧方块缺的格子被占，只能保持只有主格。 */
        void keptLone();
    }

    /**
     * 主格 tick 的全部做法：按 {@link #mainCheck} 的结果拆掉、补格（只补可替换的格子，没加载的不碰）或什么都不做。
     * 旧方块（legacy）完整时也调 filled，让本来就完整的旧方块也能记下标记。返回检查结果。
     */
    public static MainCheck runMainCheck(Cells w, MultiblockShape s, BlockPos main, Direction f, boolean legacy, Actions a) {
        MainCheck c = mainCheck(w, s, main, f, legacy);
        switch (c) {
            case DESTROY -> a.destroyMain();
            case FILL -> {
                for (int i = 1; i < s.size(); i++) {
                    BlockPos p = s.cellPos(main, f, i);
                    if (!w.isCell(p, f, i)) a.place(p, i);       // 没加载的格子 isCell 为真，不往那里放
                }
                a.filled();
            }
            case KEEP_LONE -> a.keptLone();
            case OK -> { if (legacy) a.filled(); }
        }
        return c;
    }

    /**
     * 主格在 main、朝 f 的这一套里，除第 except 格以外真正属于它的格子（已加载、同朝向、格号对得上），按格号顺序。
     * 玩家拆整套时只移除这些：只有主格的旧录音台旁边可能正好是另一台录音台，那台的格子不能跟着拆。
     */
    public static List<BlockPos> ownCells(Cells w, MultiblockShape s, BlockPos main, Direction f, int except) {
        List<BlockPos> out = new ArrayList<>(s.size() - 1);
        for (int i = 0; i < s.size(); i++) {
            BlockPos p = s.cellPos(main, f, i);
            if (i != except && w.loaded(p) && w.isCell(p, f, i)) out.add(p);
        }
        return out;
    }

    private static boolean complete(Cells w, MultiblockShape s, BlockPos main, Direction f) {
        for (int i = 1; i < s.size(); i++) if (!w.isCell(s.cellPos(main, f, i), f, i)) return false;
        return true;
    }

    /**
     * 玩家拆第 i 格的做法。dropFrom：要额外从主格掉一次的位置（只在生存模式拆非主格时；拆主格由原版战利品表掉）；
     * removeSilently：除被拆那格以外的所有格子，不掉落地移除。
     */
    public record BreakPlan(BlockPos dropFrom, List<BlockPos> removeSilently) {}

    public static BreakPlan playerBreak(MultiblockShape s, BlockPos broken, Direction f, int i, boolean creative) {
        BlockPos main = s.mainOf(broken, f, i);
        List<BlockPos> rest = new ArrayList<>(s.size() - 1);
        for (int j = 0; j < s.size(); j++) if (j != i) rest.add(s.cellPos(main, f, j));
        return new BreakPlan(i != 0 && !creative ? main : null, List.copyOf(rest));
    }
}
