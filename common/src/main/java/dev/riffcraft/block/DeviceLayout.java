package dev.riffcraft.block;

import net.minecraft.core.BlockPos;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * 设备改版（去家具）的老存档迁移的共用部分。唱机 / 刻录机 / 录音台的主格方块实体 NBT 都有一个 {@code layout}：
 * 缺省或小于 {@link #CURRENT} 的是改版前的存档（老形状），载入后在服务端排一次迁移，把老形状多出来的格子清掉
 * （{@link dev.riffcraft.block.multi.MultiblockRules#trimLegacy}），然后记成 {@link #CURRENT}；新放下的方块直接是 {@link #CURRENT}。迁移幂等。
 */
public final class DeviceLayout {
    private DeviceLayout() {}

    /** 当前的格局版本；NBT 键。 */
    public static final int CURRENT = 2;
    public static final String TAG = "layout";

    /** 录音台迁移时补偿的监听音箱数（老录音台带着两只音箱，清掉老格子时一并补给玩家）。 */
    public static final int DESK_SPEAKERS = 2;

    /**
     * 区块载入时（方块实体 setLevel）还不能改方块：排到服务器任务队列里，下一次处理任务时再跑 run；
     * 那时方块实体已移除、换了世界、区块不在了就不跑。
     */
    public static void schedule(ServerLevel sl, BlockEntity be, Runnable run) {
        sl.getServer().tell(new TickTask(sl.getServer().getTickCount(), () -> {
            if (be.isRemoved() || be.getLevel() != sl || !sl.isLoaded(be.getBlockPos())) return;
            run.run();
        }));
    }

    /** 有老存档迁移要做的主格方块实体：方块的 tick（{@link dev.riffcraft.block.multi.MultiblockBlock#tick}）在邻区块没加载完时重试用。 */
    public interface Migrating {
        /** 服务端：再跑一遍迁移（没有要做的就什么都不做）；老格子还没清完就自己排下一次 tick。 */
        void runLayoutMigration(ServerLevel sl);
    }

    /** 同 {@link #schedule}，但没有方块实体可依：位置所在区块到时还加载着才跑（放下 / 拆掉音箱、主机后的配对重算用）。 */
    public static void scheduleAt(ServerLevel sl, BlockPos pos, Runnable run) {
        sl.getServer().tell(new TickTask(sl.getServer().getTickCount(), () -> {
            if (sl.isLoaded(pos)) run.run();
        }));
    }
}
