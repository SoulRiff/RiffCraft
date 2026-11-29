package dev.riffcraft.jam.client;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.api.RiffCraftApi;
import dev.riffcraft.jam.net.LiveAudioSink;
import dev.riffcraft.platform.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * J1 实时音频的客户端总装（仅客户端；由 {@code ClientHooks} 在登录/登出/每 tick/上报演奏状态时调用）。
 * <pre>
 *  采集：AudioEngine 音频线程 ─AudioTap─▶ LiveCapture 环 ─▶ RiffCraft-JamEncode ─sendToServer─▶ 服务器
 *  接收：网络→主线程 LiveAudioSink ─▶ RemoteVoices 队列 ─▶ RiffCraft-JamDecode（抖动缓冲+解码）─▶ 每路 PcmRing
 *  播放：RiffCraft-JamOut（独立 OpenAL 设备）─RemoteMix.Bus.mix─▶ 扬声器
 * </pre>
 */
public final class LiveJam {
    private LiveJam() {}

    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    /** 约 340 ms 的采集缓冲（编码线程 5 ms 取一次，正常只积 1～2 帧）。 */
    private static final LiveCapture CAPTURE = new LiveCapture(new PcmRing(1 << 14));
    private static final RemoteVoices VOICES = new RemoteVoices(LiveJam::resolvePlayer, HeardPlayers::mutedSet, RemoteMix.global());
    private static final RemoteMixOutput OUTPUT = new RemoteMixOutput(RemoteMix.global());
    private static boolean tapAdded;
    /** 登录后到登出前为 true。1.21.1 的 Minecraft.disconnect 会在清空世界前再跑一次 tick，靠它防止登出后又把输出打开。 */
    private static volatile boolean session;
    private static ClientLevel lastLevel;

    /** 主线程：实体 id → 远程玩家 UUID（不是玩家、是自己、没有世界都返回 null）。 */
    private static UUID resolvePlayer(int entityId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        Entity e = mc.level.getEntity(entityId);
        return e instanceof Player p && p != mc.player ? p.getUUID() : null;
    }

    public static void onLogin() {
        session = true;
        OUTPUT.resetForSession();   // 上一会话的"放弃"最多持续一个会话
        try {
            if (!tapAdded) {
                RiffCraftApi.addOutputTap(CAPTURE);
                tapAdded = true;
            }
            CAPTURE.startEncoder(p -> Platform.get().network().sendToServer(p));
            VOICES.start();
            LiveAudioSink.install(p -> VOICES.offer(p, System.nanoTime()));
            if (outputAction(session, Minecraft.getInstance().level != null, ClientConfig.HEAR_OTHERS.get(), OUTPUT.running()) == OutputAction.START)
                OUTPUT.start(soundDevice());
            lastLevel = Minecraft.getInstance().level;
        } catch (Throwable t) {
            LOG.error("Live audio client setup failed", t);
        }
    }

    public static void onLogout() {
        session = false;
        LiveAudioSink.install(null);
        CAPTURE.stopEncoder();
        VOICES.stop();
        OUTPUT.stop();
        RemoteMix.global().setListener(RemoteMix.Listener.SILENT);
        lastLevel = null;
    }

    /** 主线程每 tick：换世界就清空所有路；更新听者与各路位置。 */
    public static void onTick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level != lastLevel) {
            lastLevel = level;
            VOICES.clearAll();
        }
        Player me = mc.player;
        boolean hear = ClientConfig.HEAR_OTHERS.get();
        switch (outputAction(session, level != null, hear, OUTPUT.running())) {
            case START -> OUTPUT.start(soundDevice());
            case STOP -> OUTPUT.stop();
            case NONE -> { if (OUTPUT.running()) OUTPUT.start(soundDevice()); }   // 设备选项变了：播放中也会关掉旧设备、立刻用新设备重开
        }
        if (level == null || me == null) {
            RemoteMix.global().setListener(RemoteMix.Listener.SILENT);
            return;
        }
        if (OUTPUT.status().takeGiveUpNotice()) {   // 每个会话只提示一次
            me.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.riffcraft.remote_output_gave_up")
                    .withStyle(net.minecraft.ChatFormatting.YELLOW), false);
        }
        float gain = RemoteMix.listenerGain(hear,
                mc.options.getSoundSourceVolume(SoundSource.MASTER),
                mc.options.getSoundSourceVolume(SoundSource.RECORDS),
                ClientConfig.OTHER_PLAYERS_VOLUME.get());
        Vec3 eye = me.getEyePosition();
        RemoteMix.global().setListener(new RemoteMix.Listener(eye.x, eye.y, eye.z, me.getYRot(), gain));
        VOICES.updatePositions(id -> {
            Entity e = level.getEntity(id);
            return e instanceof Player p ? p.getEyePosition() : null;
        }, eye);
    }

    /** K 菜单"其他玩家"一栏显示用。 */
    public static OutputStatus.Status outputStatus() { return OUTPUT.status().get(); }

    public enum OutputAction { START, STOP, NONE }

    /**
     * 输出设备该开还是该关（纯逻辑）：只有在会话中、有世界、开了"听见其他玩家"时才开；
     * 不在会话中或没有世界时，开着的要关。关掉"听见其他玩家"时不关设备（增益为 0），避免反复开关设备卡画面。
     */
    public static OutputAction outputAction(boolean session, boolean hasLevel, boolean hearOthers, boolean running) {
        if (!session || !hasLevel) return running ? OutputAction.STOP : OutputAction.NONE;
        return hearOthers && !running ? OutputAction.START : OutputAction.NONE;
    }

    /** 在发 PlayState 之前调：停止弹奏时先停采集，这样 PlayState(false) 之后不会再有音频包。 */
    public static void beforePlayStateSent(boolean playing) {
        if (!playing) CAPTURE.streamStopped();
    }

    /** 在发 PlayState 之后调：PlayState(true) 已经在路上 → 开一个新流（epoch+1）再开始送音频。 */
    public static void afterPlayStateSent(boolean playing) {
        if (playing && !CAPTURE.armed()) CAPTURE.streamStarted();
    }

    private static String soundDevice() {
        try {
            String d = Minecraft.getInstance().options.soundDevice().get();
            return d == null ? "" : d;
        } catch (Throwable t) {
            return "";
        }
    }
}
