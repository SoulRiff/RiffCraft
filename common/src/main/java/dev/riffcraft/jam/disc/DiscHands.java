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

    /**
     * 主手拿的是不是母带唱片物品（不管有没有数据组件）。没有组件的母带唱片（创造模式物品栏里拿的）无效：
     * 拿着它时 {@link #heldMaster()} 为 null，但这里为 true（提示"这张唱片没有录音"，而不是"请拿着母带唱片"）。
     */
    default boolean holdingMasterItem() { return heldMaster() != null; }

    /** 把主手那张母带唱片的数据组件换成 d（§19 改标签颜色，只改物品）；主手不是带组件的母带唱片时返回 false、什么也不改。 */
    boolean replaceHeldMaster(MasterDisc d);

    /** 创造模式：刻录仍要求背包里有空白唱片，但不扣（原版惯例：不消耗材料）。 */
    default boolean creative() { return false; }

    /** 动作栏提示（翻译键 + 参数）。 */
    void tell(String key, Object... args);
}
