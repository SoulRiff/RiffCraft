package dev.riffcraft.jam.client;

import dev.riffcraft.ClientConfig;
import dev.riffcraft.api.RiffCraftApi;
import dev.riffcraft.jam.net.LiveAudioSink;
import dev.riffcraft.platform.DevHooks;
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
 * 上传（编码线程）只在 {@link #uploadAllowed} 时存在：开了"让附近玩家听到我"、服务器有 live_audio_up 频道（0.1.1）、
 * 服务器说实时音频开着（{@link ServerLiveAudio}），并且不是没开局域网的单人世界。输出设备懒打开：总线上第一次有声源时开，
 * 总线空了约 {@value #OUTPUT_IDLE_CLOSE_SECONDS} 秒后关。
 */
public final class LiveJam {
    private LiveJam() {}

    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    /** 约 340 ms 的采集缓冲（编码线程 5 ms 取一次，正常只积 1～2 帧）。 */
    private static final LiveCapture CAPTURE = new LiveCapture(new PcmRing(1 << 14));
    private static final RemoteVoices VOICES = new RemoteVoices(LiveJam::resolvePlayer, HeardPlayers::mutedSet, RemoteMix.global());
    private static final RemoteMixOutput OUTPUT = new RemoteMixOutput(RemoteMix.global());
    private static boolean tapAdded;
    /** 主线程：最近发出的 PlayState 是不是"在弹"。 */
    private static boolean sentPlaying;
    /** 主线程：上一 tick 算出的 {@link #uploadAllowed}。 */
    private static boolean uploadOk;
    private static final IdleClock IDLE = new IdleClock();
    /** 登录后到登出前为 true。1.21.1 的 Minecraft.disconnect 会在清空世界前再跑一次 tick，靠它防止登出后又把输出打开。 */
    private static volatile boolean session;
    private static ClientLevel lastLevel;
    /** 录音台面板开着：预热远程输出设备（不放东西），免得开录时设备才打开、吞掉预备拍的第一下。主线程。 */
    private static boolean warm;
    /** 面板刚关：等到没有待录的一条，再看总线上还有没有别的声源，没有就关设备。 */
    private static boolean unwarmPending;
    /** 本机有一条待录（刚按录音 / 预备拍 / 在录）：由 RecordClient 每 tick（在本类之前）设置。 */
    private static boolean recordPending;

    /** 主线程：实体 id → 远程玩家 UUID（不是玩家、是自己、没有世界都返回 null）。 */
    private static UUID resolvePlayer(int entityId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        Entity e = mc.level.getEntity(entityId);
        if (DevHooks.ACTIVE && DevHooks.INSTANCE.loopback() && e == mc.player)
            return mc.player.getUUID();   // 测试钩子 loopback：服务器把自己的声音发回来，接收端不过滤自己
        return e instanceof Player p && p != mc.player ? p.getUUID() : null;
    }

    public static void onLogin() {
        session = true;
        OUTPUT.resetForSession();   // 上一会话的"放弃"最多持续一个会话
        try {
            if (DevHooks.ACTIVE && DevHooks.INSTANCE.sender()) {
                CAPTURE.setForceSend(true);   // 测试：主音量 0 时木吉他的链路增益也是 0，仍然要送合成咔哒
            }
            if (DevHooks.ACTIVE && DevHooks.INSTANCE.receiver())
                RemoteMix.global().setSourceTap(DevHooks.INSTANCE::onSource);
            if (!tapAdded) {
                RiffCraftApi.addOutputTap(CAPTURE);
                tapAdded = true;
            }
            // 编码线程与输出设备都不在这里开：onTick 按 uploadAllowed / 总线上有没有声源决定
            VOICES.start();
            LiveAudioSink sink = p -> VOICES.offer(p, System.nanoTime());
            LiveAudioSink.install(DevHooks.INSTANCE.wrapSink(sink));
            lastLevel = Minecraft.getInstance().level;
        } catch (Throwable t) {
            LOG.error("Live audio client setup failed", t);
        }
    }

    public static void onLogout() {
        session = false;
        warm = false;
        unwarmPending = false;
        recordPending = false;
        sentPlaying = false;
        uploadOk = false;
        ServerLiveAudio.reset();
        IDLE.reset();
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
        updateUpload(mc);
        boolean hear = ClientConfig.HEAR_OTHERS.get();
        boolean hasSources = RemoteMix.global().sources().length > 0;
        // 节拍器（本机声源）和录音台回放（投影声源）不受"听见其他玩家"开关影响
        boolean wantOutput = hear || RemoteMix.global().hasLocalSource() || RemoteMix.global().hasProjectionSource();
        long idle = IDLE.update(hasSources || warm, System.nanoTime());
        if (unwarmPending && !warm && !recordPending) {
            unwarmPending = false;
            if (closeWhenUnwarmed(OUTPUT.running(), hasSources, recordPending)) OUTPUT.stop();
        }
        OUTPUT.tick(System.nanoTime());   // WASAPI 远程输出稳定后删崩溃哨兵锁（文件 I/O 在主线程）
        switch (outputAction(session, level != null, wantOutput, OUTPUT.running(), hasSources, idle, warm)) {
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
        float local = (float) Math.max(0.0, mc.options.getSoundSourceVolume(SoundSource.MASTER));   // 节拍器：只跟主音量
        float projection = RemoteMix.projectionGain(mc.options.getSoundSourceVolume(SoundSource.MASTER),
                mc.options.getSoundSourceVolume(SoundSource.RECORDS));   // 录音台回放：主音量 × 唱片机，不乘"其他玩家"
        RemoteMix.global().setListener(new RemoteMix.Listener(eye.x, eye.y, eye.z, me.getYRot(), gain, local, projection));
        VOICES.updatePositions(id -> {
            Entity e = level.getEntity(id);
            return e instanceof Player p ? p.getEyePosition() : null;
        }, eye);
    }

    /** 录音台面板打开 / 关闭时调（主线程）：开着时预热远程输出设备。 */
    public static void setOutputWarm(boolean on) {
        if (warm && !on) unwarmPending = true;
        warm = on;
    }

    /** RecordClient 每 tick 调：本机有没有待录的一条（有就不关预热的设备）。 */
    public static void setRecordPending(boolean pending) { recordPending = pending; }

    /** 面板关了以后要不要关设备：开着、总线上没有别的声源（附近没人在弹），并且没有待录的一条。 */
    public static boolean closeWhenUnwarmed(boolean running, boolean hasSources, boolean recordPending) {
        return running && !hasSources && !recordPending;
    }

    /** K 菜单"重试 WASAPI"：远程输出也重新试 WASAPI（正在播放就立刻重开）。 */
    public static void retryWasapiOutput() { OUTPUT.retryWasapi(); }

    /** 远程输出的 WASAPI 回退过 / 被崩溃保护禁用了。 */
    public static boolean wasapiOutputNeedsRetry() { return OUTPUT.wasapiNeedsRetry(); }

    /** K 菜单"其他玩家"一栏显示用。 */
    public static OutputStatus.Status outputStatus() { return OUTPUT.status().get(); }

    public enum OutputAction { START, STOP, NONE }

    static final int OUTPUT_IDLE_CLOSE_SECONDS = 30;
    /** 总线空了这么久就关掉输出设备。 */
    public static final long OUTPUT_IDLE_CLOSE_NANOS = OUTPUT_IDLE_CLOSE_SECONDS * 1_000_000_000L;

    /**
     * 输出设备该开还是该关（纯逻辑）：在会话中、有世界、开了"听见其他玩家"、并且总线上有声源（附近有人在弹，或附属模组的声源）
     * 时才开；总线空了 {@link #OUTPUT_IDLE_CLOSE_NANOS} 后关（短暂的空档不关，免得反复开关设备卡画面）。
     * 不在会话中或没有世界时，开着的要关。关掉"听见其他玩家"时不因此关设备（增益为 0）。
     * 调用方在总线上有本机声源（录音节拍器）时把 hearOthers 当作 true 传入。
     */
    public static OutputAction outputAction(boolean session, boolean hasLevel, boolean hearOthers, boolean running,
                                            boolean hasSources, long idleNanos) {
        return outputAction(session, hasLevel, hearOthers, running, hasSources, idleNanos, false);
    }

    /** 同上；warm = 录音台面板开着：总线空着、关了"听见其他玩家"也开设备（只放静音），开着就不因空闲而关。 */
    public static OutputAction outputAction(boolean session, boolean hasLevel, boolean hearOthers, boolean running,
                                            boolean hasSources, long idleNanos, boolean warm) {
        if (warm && session && hasLevel) return running ? OutputAction.NONE : OutputAction.START;
        if (!session || !hasLevel) return running ? OutputAction.STOP : OutputAction.NONE;
        if (running) return !hasSources && idleNanos >= OUTPUT_IDLE_CLOSE_NANOS ? OutputAction.STOP : OutputAction.NONE;
        return hearOthers && hasSources ? OutputAction.START : OutputAction.NONE;
    }

    /** 总线空了多久（主线程每 tick 调）。 */
    static final class IdleClock {
        private long since = Long.MIN_VALUE;

        long update(boolean hasSources, long now) {
            if (hasSources) { since = Long.MIN_VALUE; return 0; }
            if (since == Long.MIN_VALUE) { since = now; return 0; }
            return now - since;
        }

        void reset() { since = Long.MIN_VALUE; }
    }

    /**
     * 要不要编码并上传自己的演奏（纯逻辑）。都满足才上传：在会话中、开了"让附近玩家听到我"、服务器有 live_audio_up 频道、
     * 服务器发来的 LiveAudioConfig 说开着（0.1.0 服务器两样都没有）、不是没开局域网的单人世界（没人能听，不花 CPU）。
     * 不满足时连编码线程都不开。
     */
    public static boolean uploadAllowed(boolean session, boolean shareLive, boolean serverHasChannel, boolean serverEnabled,
                                        boolean singleplayer, boolean publishedToLan) {
        return session && shareLive && serverHasChannel && serverEnabled && (!singleplayer || publishedToLan);
    }

    /** 主线程每 tick：按 uploadAllowed 开关编码线程；允许且已发出 PlayState(true) 时开始送（中途打开开关、开局域网也能接上）。 */
    private static void updateUpload(Minecraft mc) {
        var sp = mc.getSingleplayerServer();
        boolean share = ClientConfig.SHARE_LIVE.get();
        boolean possible = uploadAllowed(session, true,
                mc.getConnection() != null && Platform.get().network().serverAccepts(dev.riffcraft.jam.net.LiveAudioPayload.LiveAudioUp.TYPE),
                ServerLiveAudio.enabled(), sp != null, sp != null && sp.isPublished());
        boolean ok = share && possible;
        if (LiveShareNotice.offNoticeDue(sentPlaying, share, possible, ClientConfig.SHARE_OFF_NOTICE_SHOWN.get()) && mc.player != null) {
            ClientConfig.SHARE_OFF_NOTICE_SHOWN.set(true);
            mc.player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.riffcraft.share_live_off_notice",
                    dev.riffcraft.client.KeyHints.audioSettings()).withStyle(net.minecraft.ChatFormatting.GRAY), false);
        }
        uploadOk = ok;
        if (!ok) {
            CAPTURE.streamStopped();
            if (CAPTURE.encoderRunning()) CAPTURE.stopEncoder();
            return;
        }
        if (!CAPTURE.encoderRunning()) CAPTURE.startEncoder(p -> Platform.get().network().sendToServer(p));
        if (sentPlaying && !CAPTURE.armed()) arm(mc);
    }

    private static void arm(Minecraft mc) {
        CAPTURE.streamStarted();
        try {
            var sp = mc.getSingleplayerServer();
            var sd = mc.getCurrentServer();
            String key = LiveShareNotice.serverKey(sp != null, sp != null ? sp.getWorldData().getLevelName() : null, sd != null ? sd.ip : null);
            if (mc.player != null && LiveShareNotice.take(key, ClientConfig.LIVE_NOTICE_SERVERS::get, ClientConfig.LIVE_NOTICE_SERVERS::set)) {
                mc.player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.riffcraft.share_live_notice",
                                dev.riffcraft.client.KeyHints.audioSettings())
                        .withStyle(net.minecraft.ChatFormatting.GRAY), false);
            }
        } catch (Throwable t) {
            LOG.debug("Live audio notice failed", t);
        }
    }

    /** 在发 PlayState 之前调：停止弹奏时先停采集，这样 PlayState(false) 之后不会再有音频包。 */
    public static void beforePlayStateSent(boolean playing) {
        if (!playing) {
            sentPlaying = false;
            CAPTURE.streamStopped();
        }
    }

    /** 在发 PlayState 之后调：PlayState(true) 已经在路上 → 允许上传时开一个新流（epoch+1）再开始送音频。 */
    public static void afterPlayStateSent(boolean playing) {
        if (!playing) return;
        boolean first = !sentPlaying;   // 演奏中状态变化也会再发 PlayState(true)，日志只记开弹那一次
        sentPlaying = true;
        if (first && !uploadOk) LOG.info("Live sharing: off, nothing is sent (shareLiveOptIn={})", ClientConfig.SHARE_LIVE.get());
        if (uploadOk && CAPTURE.encoderRunning() && !CAPTURE.armed()) arm(Minecraft.getInstance());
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
