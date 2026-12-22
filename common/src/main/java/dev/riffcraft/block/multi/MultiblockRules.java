package dev.riffcraft.block.multi;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 多方块的全部规则（纯逻辑）：放置、相邻格变化、主格检查、玩家拆除、老形状的迁移。{@link MultiblockBlock} 只负责调用和读写世界。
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
        // 改版前老形状里多出来的格子（格号超出新形状）：不查主格（下标越界），直接变空气；主格的迁移会清掉其余的
        if (i >= s.size()) return Sibling.REMOVE_SELF;
        BlockPos main = s.mainOf(self, f, i);
        if (i != 0) return w.isCell(main, f, 0) ? Sibling.KEEP : Sibling.REMOVE_SELF;
        return complete(w, s, main, f) ? Sibling.KEEP : Sibling.CHECK_MAIN;
    }

    /**
     * other 是不是同一套里除 self 以外的格子。2×2（老形状）的对角格和主格不相邻，它没了只有相邻的非主格收得到通知，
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

    public enum MainCheck { OK, DESTROY }

    /** 主格检查：完整 → OK；缺格 → DESTROY（整体拆掉，主格按战利品表掉 1 个）。 */
    public static MainCheck mainCheck(Cells w, MultiblockShape s, BlockPos main, Direction f) {
        return complete(w, s, main, f) ? MainCheck.OK : MainCheck.DESTROY;
    }

    /** 主格检查的世界写入（游戏里是 MultiblockBlock 绑在 ServerLevel 上的实现，测试用假的）。 */
    public interface Actions {
        /** DESTROY：destroyBlock(主格, true)，主格按战利品表掉 1 个。 */
        void destroyMain();
    }

    /** 主格 tick 的全部做法：缺格就拆掉，否则什么都不做。返回检查结果。 */
    public static MainCheck runMainCheck(Cells w, MultiblockShape s, BlockPos main, Direction f, Actions a) {
        MainCheck c = mainCheck(w, s, main, f);
        if (c == MainCheck.DESTROY) a.destroyMain();
        return c;
    }

    // ───────────── 设备改版（去家具）的老存档迁移 ─────────────

    /** 老形状里不在新形状里的格号（按老形状的下标，坐标不在新形状里的）。例如录音台 [1, 2, 3]，唱机 [1]，刻录机 [2, 3]。 */
    public static List<Integer> staleCells(MultiblockShape legacy, MultiblockShape now) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < legacy.size(); i++) if (!now.cells().contains(legacy.cells().get(i))) out.add(i);
        return out;
    }

    /**
     * 清掉老形状多出来的格子：只清确实是本套的老格子（已加载、同朝向、格号对得上），别的方块和别的套的格子不动。
     * 清的方式由 clear 决定（游戏里是 setBlock 成空气、不掉落）。返回清掉的格数。
     */
    public static int trimLegacy(Cells w, MultiblockShape legacy, MultiblockShape now, BlockPos main, Direction f,
                                 java.util.function.Consumer<BlockPos> clear) {
        int n = 0;
        for (int i : staleCells(legacy, now)) {
            BlockPos p = legacy.cellPos(main, f, i);
            if (w.loaded(p) && w.isCell(p, f, i)) {
                clear.accept(p);
                n++;
            }
        }
        return n;
    }

    /** 老格子所在的区块是否都已加载：没加载完就不算迁移完（等下次载入再清），免得留下清不掉的老格子。 */
    public static boolean staleCellsLoaded(Cells w, MultiblockShape legacy, MultiblockShape now, BlockPos main, Direction f) {
        for (int i : staleCells(legacy, now)) if (!w.loaded(legacy.cellPos(main, f, i))) return false;
        return true;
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
