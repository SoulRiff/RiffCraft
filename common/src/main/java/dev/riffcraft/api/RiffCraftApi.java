package dev.riffcraft.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * RiffCraft 对外入口：注册信号链插入点、输出监听、额外的箱头方块。
 * 线程：注册在模组初始化/客户端设置阶段做；输出监听可以随时加减（音频线程读快照数组，无锁）。
 */
public final class RiffCraftApi {
    private RiffCraftApi() {}

    /** API 版本：接口有不兼容变化时加 1。v2：服务器事件改走 {@link dev.riffcraft.api.event.RiffEvents}（不再用 NeoForge 事件总线）。 */
    public static final int API_VERSION = 2;

    private static final List<ChainStage> STAGES = new ArrayList<>();
    private static volatile AudioTap[] taps = new AudioTap[0];
    private static final List<Supplier<? extends net.minecraft.world.level.block.Block>> AMP_BLOCKS = new ArrayList<>();

    // ---------------- 信号链插入点
    public static synchronized void registerChainStage(ChainStage stage) {
        STAGES.add(java.util.Objects.requireNonNull(stage));
    }

    /** 已注册的插入点（只读）。音频引擎启动时读取。 */
    public static synchronized List<ChainStage> chainStages() {
        return Collections.unmodifiableList(new ArrayList<>(STAGES));
    }

    // ---------------- 输出监听
    public static synchronized void addOutputTap(AudioTap tap) {
        AudioTap[] a = java.util.Arrays.copyOf(taps, taps.length + 1);
        a[a.length - 1] = java.util.Objects.requireNonNull(tap);
        taps = a;
    }

    public static synchronized void removeOutputTap(AudioTap tap) {
        taps = java.util.Arrays.stream(taps).filter(t -> t != tap).toArray(AudioTap[]::new);
    }

    /** 当前监听（快照数组，音频线程直接遍历，不分配）。 */
    public static AudioTap[] outputTaps() { return taps; }

    // ---------------- 额外的箱头 / 二合一方块
    /**
     * 附属模组的箱头/二合一方块（{@code AmpHeadBlock} 或其子类）要用 RiffCraft 的箱头方块实体（存旋钮），
     * 在注册方块的同时调用：{@code RiffCraftApi.addAmpBlock(MY_AMP)}（DeferredBlock 本身就是 Supplier）。
     * 必须在方块实体类型构建之前（模组构造阶段）调用。
     */
    public static synchronized void addAmpBlock(Supplier<? extends net.minecraft.world.level.block.Block> block) {
        AMP_BLOCKS.add(block);
    }

    public static synchronized List<Supplier<? extends net.minecraft.world.level.block.Block>> extraAmpBlocks() {
        return List.copyOf(AMP_BLOCKS);
    }

    /** 仅供测试：清空注册。 */
    static synchronized void clearForTests() {
        STAGES.clear();
        taps = new AudioTap[0];
        AMP_BLOCKS.clear();
    }
}
