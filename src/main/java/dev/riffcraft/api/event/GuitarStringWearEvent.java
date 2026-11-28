package dev.riffcraft.api.event;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * 服务器上，琴弦即将磨损时触发（NeoForge.EVENT_BUS）。取消 = 这一次不磨；改 {@link #setAmount} = 改磨损量（秒）。
 * 例：附属模组的"不锈钢弦"减半磨损、某个维度里不磨损。
 */
public class GuitarStringWearEvent extends PlayerEvent implements ICancellableEvent {
    private final ItemStack guitar;
    private int amount;

    public GuitarStringWearEvent(Player player, ItemStack guitar, int amount) {
        super(player);
        this.guitar = guitar;
        this.amount = amount;
    }

    /** 副手那把正在弹的吉他（可以读组件，不要换掉它）。 */
    public ItemStack getGuitar() { return guitar; }

    public int getAmount() { return amount; }

    public void setAmount(int amount) { this.amount = Math.max(0, amount); }
}
