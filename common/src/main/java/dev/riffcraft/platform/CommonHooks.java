package dev.riffcraft.platform;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.api.event.GuitarStringWearEvent;
import dev.riffcraft.api.event.RiffEvents;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.item.StringRules;
import dev.riffcraft.net.StringWear;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

/** 加载器无关的服务端钩子：各加载器的事件订阅只负责转发到这里。 */
public final class CommonHooks {
    private CommonHooks() {}

    /** 每个玩家 tick 末尾：按演奏状态磨损副手吉他的琴弦（真在出声时每秒 −1，磨完变回没上弦）。 */
    public static void onPlayerTick(Player p) {
        if (p.level().isClientSide || p.tickCount % 20 != 0) return;
        int[] st = StringWear.state(p.getUUID());
        if (st == null || !StringRules.wearsNow(st[0] == 1, st[1])) return;
        var guitar = p.getOffhandItem();
        if (!(guitar.getItem() instanceof GuitarItem g) || g.isLegacy()) return;
        Integer life = guitar.get(ModRegistry.STRINGS.get());
        if (life == null) return;
        var ev = new GuitarStringWearEvent(p, guitar, 1);
        RiffEvents.STRING_WEAR.post(ev);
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

    /** 玩家进服（服务端）：把实时音频设置发给 0.1.1 客户端。服务器配置只在启动时读，改了要重启，所以登录时发一次就够。 */
    public static void onPlayerLogin(Player p) {
        if (p instanceof net.minecraft.server.level.ServerPlayer sp) dev.riffcraft.jam.net.LiveAudioRelay.sendConfig(sp);
    }

    public static void onPlayerLogout(Player p) {
        StringWear.forget(p.getUUID());
        dev.riffcraft.guide.Milestones.GATE.forget(p.getUUID());
        dev.riffcraft.jam.net.LiveAudioRelay.forget(p.getUUID());
        var songs = dev.riffcraft.jam.song.SongService.get();
        if (songs != null) songs.logout(p.getUUID());     // 他在录的那条立即作废
        if (songs != null && songs.discService() != null) songs.discService().forget(p.getUUID());   // 他的导出作废
    }

    /** 服务器启动、载入世界之前：建录音台服务（方块实体载入时要向它登记）。 */
    public static void onServerStarting(net.minecraft.server.MinecraftServer server) {
        dev.riffcraft.jam.song.SongService.start(server);
    }

    /** 每个服务器 tick 末尾：推进录音台状态机。 */
    public static void onServerTick(net.minecraft.server.MinecraftServer server) {
        dev.riffcraft.jam.song.SongService.serverTick(server);
    }

    public static void onServerStopped(net.minecraft.server.MinecraftServer server) {
        dev.riffcraft.jam.song.SongService.stop();
    }
}
