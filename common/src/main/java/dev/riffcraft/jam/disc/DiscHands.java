package dev.riffcraft.jam.disc;

/**
 * 刻录 / 导入时对一名玩家背包的最小操作（纯接口，测试里换成假背包）。真服务器上是 {@link PlayerDiscHands}。
 */
public interface DiscHands {
    /** 背包里空白唱片的总数。 */
    int blankCount();

    /** 扣 1 张空白唱片；没有可扣的返回 false（什么也不改）。创造模式下 {@link DiscService} 不调它。 */
    boolean consumeBlank();

    /** 给一张母带唱片。永不失败：背包满时掉在玩家脚下。 */
    void giveMaster(MasterDisc d);

    /** 主手拿着的母带唱片；不是母带唱片（或没有数据组件）返回 null。只看主手。 */
    MasterDisc heldMaster();

    /** 创造模式：刻录仍要求背包里有空白唱片，但不扣（原版惯例：不消耗材料）。 */
    default boolean creative() { return false; }

    /** 动作栏提示（翻译键 + 参数）。 */
    void tell(String key, Object... args);
}
