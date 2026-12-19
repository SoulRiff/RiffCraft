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
    private static boolean ampSealed;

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

    // ---------------- 录音台（服务器）
    /**
     * 服务器上当前在放的歌（已载入的录音台和唱机（见 {@link PlayingSong#source()}）里开始时刻 ≥ 0 的，含录音预备拍里开始时刻在将来的）。
     * 返回不可变列表，元素是不可变快照；任何线程都可以调（读的是服务器主线程最近一次发布的快照）。
     * 不在服务器上（纯客户端、服务器没在运行）时为空列表。"现在有哪些在放"以这里为准：它也反映区块载入 / 卸载
     * （进出内存的录音台 / 唱机），而 {@link dev.riffcraft.api.event.RiffEvents#SONG_PLAYBACK} 只报走带变化（开始 / 停止），
     * 区块载入 / 卸载和服务器关闭都不发事件。
     */
    public static List<PlayingSong> currentSongs() {
        dev.riffcraft.jam.song.SongService s = dev.riffcraft.jam.song.SongService.get();
        return s == null ? List.of() : s.playingSongs();
    }

    // ---------------- 额外的箱头 / 二合一方块
    /**
     * 附属模组的箱头/二合一方块（{@code AmpHeadBlock} 或其子类）要用 RiffCraft 的箱头方块实体（存旋钮），
     * 调用：{@code RiffCraftApi.addAmpBlock(MY_AMP)}，参数是任意 {@code Supplier<? extends Block>}（例如平台层的 {@code Reg}）。
     * 必须在 RiffCraft 构建箱头方块实体类型之前调用，各加载器的时机：
     * <ul>
     * <li>NeoForge：模组构造阶段（方块实体类型在注册事件里才构建）。</li>
     * <li>Fabric：注册是立即的，且模组初始化顺序没有保证，所以必须实现 {@link RiffCraftAddon}，
     * 在 fabric.mod.json 的 {@code "riffcraft"} 入口里调用；RiffCraft 保证先跑完这些入口再注册。</li>
     * </ul>
     * 太晚调用会记一条警告并返回 false（方块不会加入）。
     *
     * @return true 表示已加入；false 表示太晚了
     */
    public static synchronized boolean addAmpBlock(Supplier<? extends net.minecraft.world.level.block.Block> block) {
        if (ampSealed) {
            dev.riffcraft.RiffCraft.LOG.warn("RiffCraftApi.addAmpBlock called after the amp block entity type was built; "
                    + "the block was NOT added. Call it during mod construction (NeoForge) or from a \"riffcraft\" entrypoint (Fabric).");
            return false;
        }
        AMP_BLOCKS.add(block);
        return true;
    }

    /**
     * 箱头方块实体类型构建时调用：之后再 addAmpBlock 视为太晚。
     * <p>@apiNote Internal：仅供 RiffCraft 自己的 {@code ModRegistry} 调用（跨包所以必须是 public），附属模组不要调用，也不属于 API 稳定范围。
     */
    public static synchronized void sealAmpBlocks() { ampSealed = true; }

    public static synchronized List<Supplier<? extends net.minecraft.world.level.block.Block>> extraAmpBlocks() {
        return List.copyOf(AMP_BLOCKS);
    }

    /** 仅供测试：清空注册。 */
    static synchronized void clearForTests() {
        STAGES.clear();
        taps = new AudioTap[0];
        AMP_BLOCKS.clear();
        ampSealed = false;
    }
}
