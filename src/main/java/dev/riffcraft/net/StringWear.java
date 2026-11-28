package dev.riffcraft.net;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.StringRules;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 服务器上按演奏状态磨损副手吉他的琴弦：真在出声时每秒 −1，磨完就变回没上弦。 */
@EventBusSubscriber(modid = RiffCraft.MODID)
public final class StringWear {
    private StringWear() {}

    /** 玩家最近一次上报的演奏状态：{playing ? 1 : 0, 电平 0–15}。 */
    private static final Map<UUID, int[]> STATE = new ConcurrentHashMap<>();

    public static void update(Player p, boolean playing, int level) {
        STATE.put(p.getUUID(), new int[]{playing ? 1 : 0, level});
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Post e) {
        Player p = e.getEntity();
        if (p.level().isClientSide || p.tickCount % 20 != 0) return;
        int[] st = STATE.get(p.getUUID());
        if (st == null || !StringRules.wearsNow(st[0] == 1, st[1])) return;
        var guitar = p.getOffhandItem();
        if (!(guitar.getItem() instanceof GuitarItem g) || g.isLegacy()) return;
        Integer life = guitar.get(ModRegistry.STRINGS.get());
        if (life == null) return;
        var ev = net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new dev.riffcraft.api.event.GuitarStringWearEvent(p, guitar, 1));
        if (ev.isCanceled() || ev.getAmount() == 0) return;
        int left = StringRules.wear(life, ev.getAmount());
        if (left > 0) {
            guitar.set(ModRegistry.STRINGS.get(), left);
            return;
        }
        guitar.remove(ModRegistry.STRINGS.get());           // 磨断：变回没上弦的吉他
        p.displayClientMessage(Component.translatable("message.riffcraft.strings_broke"), true);
        p.level().playSound(null, p.blockPosition(), net.minecraft.sounds.SoundEvents.ITEM_BREAK,
                net.minecraft.sounds.SoundSource.PLAYERS, 0.6f, 1.4f);
    }

    @SubscribeEvent
    public static void logout(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e) {
        STATE.remove(e.getEntity().getUUID());
    }
}
