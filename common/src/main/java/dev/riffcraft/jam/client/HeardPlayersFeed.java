package dev.riffcraft.jam.client;

import dev.riffcraft.jam.net.LiveAudioPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** 把收到的 {@link LiveAudioPayload.LiveAudioDown} 登记进 {@link HeardPlayers}（只登记，不放声音）。仅客户端调用。 */
public final class HeardPlayersFeed {
    private HeardPlayersFeed() {}

    public static void note(LiveAudioPayload.LiveAudioDown p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return;
        Entity e = mc.level.getEntity(p.senderEntityId());
        if (e instanceof Player pl) HeardPlayers.noteActive(pl.getUUID(), pl.getGameProfile().getName(), System.nanoTime());
    }
}
