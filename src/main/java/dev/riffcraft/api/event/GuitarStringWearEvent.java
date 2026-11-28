package dev.riffcraft.api.event;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * 服务器上，琴弦即将磨损时触发（{@link RiffEvents#STRING_WEAR}，API v2，两个加载器通用）。
 * 取消 = 这一次不磨；改 {@link #setAmount} = 改磨损量（秒）。
 * 例：附属模组的"不锈钢弦"减半磨损、某个维度里不磨损。
 */
public class GuitarStringWearEvent {
    private final Player player;
    private final ItemStack guitar;
    private int amount;
    private boolean canceled;

    public GuitarStringWearEvent(Player player, ItemStack guitar, int amount) {
        this.player = player;
        this.guitar = guitar;
        this.amount = amount;
    }

    public Player getEntity() { return player; }

    /** 副手那把正在弹的吉他（可以读组件，不要换掉它）。 */
    public ItemStack getGuitar() { return guitar; }

    public int getAmount() { return amount; }

    public void setAmount(int amount) { this.amount = Math.max(0, amount); }

    public boolean isCanceled() { return canceled; }

    public void setCanceled(boolean canceled) { this.canceled = canceled; }
}
