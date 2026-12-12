package dev.riffcraft.jam.record;

import dev.riffcraft.ModRegistry;
import dev.riffcraft.RiffCraft;
import dev.riffcraft.api.RiffCraftApi;
import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.client.play.StrumAnimator;
import dev.riffcraft.client.render.GuitarPose;
import dev.riffcraft.item.GuitarItem;
import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.client.LiveJam;
import dev.riffcraft.jam.client.RemoteMix;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.platform.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * 客户端录音总装（仅客户端；由 {@code ClientHooks} 在登录 / 登出 / 每 tick 调用）。
 * <ul>
 * <li>某台录音台的状态显示"我是录音者、在预备拍"时自动开录：起点 = 阶段开始 + 1 小节，长度 = 一轮；节拍器加进播放混音。</li>
 * <li>每 tick 采一帧时间线、推进上传；录音台被拆、回到空闲（没等到我的音轨）、换人录、断线都会取消并丢掉一切。</li>
 * </ul>
 */
public final class RecordClient {
    private RecordClient() {}

    /** 补偿 = 拨弦到 tap（引擎 inputMs + blockMs）+ 节拍器渲染到出声（远程混音输出延迟）；引擎自己的输出延迟不算。 */
    static final TrackRecorder RECORDER = new TrackRecorder(System::nanoTime, n -> ClockClient.SYNC.serverNowNanos(n),
            RecordClient::pluckToTapMs, RecordClient::clickToEarMs, TrackRecorder.opusEncoders(),
            p -> Platform.get().network().sendToServer(p), true);
    /**
     * 按总线的共享时钟（块服务器时刻）打拍，和录音台音轨用同一个值，两者逐样本对齐；
     * 对齐时记下总线上那一块的真实提前量（= 录音者听到咔嗒比渲染晚多少）。
     */
    static final Metronome METRONOME = new Metronome(() -> RemoteMix.global().chunkServerNanos(),
            () -> RemoteMix.global().blockLeadMicros());
    /** 最近一次在面板上按"录音"的本机毫秒。 */
    private static long recordRequestedMs = Long.MIN_VALUE;
    private static boolean tapAdded;
    /** 最近一次开录对应的 (录音台, 阶段开始)：同一次预备拍取消后不再重开。 */
    private static BlockPos lastPos;
    private static long lastPhaseStart = Long.MIN_VALUE;

    private static double pluckToTapMs() { return TrackRecorder.pluckToTapMs(ClientAudio.ENGINE.latency()); }

    private static double clickToEarMs() { return METRONOME.clickToEarMs(); }

    /** 面板发出"录音"命令时调：状态回来之前也别关预热的输出设备。 */
    public static void noteRecordRequested() { recordRequestedMs = DeskClient.nowMs(); }

    public static void onLogin() {
        if (!tapAdded) {
            RiffCraftApi.addOutputTap(RECORDER.tap());
            tapAdded = true;
        }
        reset();
    }

    public static void onLogout() { reset(); }

    private static void reset() {
        RECORDER.cancel();
        stopMetronome();
        lastPos = null;
        lastPhaseStart = Long.MIN_VALUE;
        recordRequestedMs = Long.MIN_VALUE;
        LiveJam.setRecordPending(false);
    }

    /** 面板用：本机正在为这台录音台上传时的进度（0～1），否则 −1。 */
    public static double uploadProgress(BlockPos pos) {
        BlockPos d = RECORDER.desk();
        return d != null && d.equals(pos) ? RECORDER.progress().getAsDouble() : -1;
    }

    public static void onTick() {
        Minecraft mc = Minecraft.getInstance();
        Player me = mc.player;
        if (me == null || mc.level == null) {
            if (RECORDER.active()) reset();
            return;
        }
        long nanos = System.nanoTime();
        long serverNanos = ClockClient.SYNC.serverNowNanos(nanos);
        if (RECORDER.active()) {
            if (!TrackRecorder.deskWantsUs(DeskStates.CLIENT.get(RECORDER.desk()), me.getUUID())) {
                RECORDER.cancel();   // 被拆 / 回到空闲 / 换人：成功上传后服务器回到空闲也走这里，此时已无东西可丢
            }
        } else if (ClockClient.SYNC.synced()) {
            for (DeskStates.Entry e : DeskStates.CLIENT.all()) {
                SongState st = e.state();
                TrackRecorder.Arming a = TrackRecorder.armingFor(st, me.getUUID());
                if (a == null || (st.pos().equals(lastPos) && st.phaseStartedAtServerMs() == lastPhaseStart)) continue;
                lastPos = st.pos();
                lastPhaseStart = st.phaseStartedAtServerMs();
                try {
                    RECORDER.arm(st.pos(), a.startServerMs(), a.lengthSamples());
                    RECORDER.setLook(look(mc, me));
                    METRONOME.start(Metronome.Schedule.of(st.song(), a.startServerMs()));
                    RemoteMix.addSource(METRONOME);
                } catch (RuntimeException ex) {
                    RiffCraft.LOG.warn("Cannot start recording: {}", ex.toString());
                    RECORDER.cancel();
                }
                break;
            }
        }
        if (RECORDER.active()) {
            float level = ClientAudio.localLevel();
            RECORDER.sampleTimeline(serverNanos, ClientAudio.isPlaying(), (byte) Math.round(level * 15f),
                    StrumAnimator.armPitch(level, nanos / 1e9), me.getYRot(), me.getXRot(), me.yBodyRot, me.position());
            RECORDER.tick(DeskClient.nowMs(), serverNanos);
        }
        if (!RECORDER.active() || METRONOME.finished(Math.floorDiv(serverNanos, 1_000_000L))) stopMetronome();
        boolean countIn = false;
        for (DeskStates.Entry e : DeskStates.CLIENT.all()) {
            SongState st = e.state();
            if (me.getUUID().equals(st.recorder()) && st.phase() == dev.riffcraft.jam.net.SongPayloads.RecPhase.COUNT_IN) countIn = true;
        }
        long since = recordRequestedMs == Long.MIN_VALUE ? -1 : DeskClient.nowMs() - recordRequestedMs;
        LiveJam.setRecordPending(TrackRecorder.recordPending(RECORDER.active(), countIn, since));
    }

    private static void stopMetronome() {
        if (!METRONOME.running()) return;
        METRONOME.stop();
        RemoteMix.removeSource(METRONOME);
    }

    /** 录音开始时的吉他外观与皮肤。 */
    private static TrackRecorder.Look look(Minecraft mc, Player me) {
        ItemStack g = GuitarPose.guitarStack(me);
        String id = g.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(g.getItem()).toString();
        int color = 0;
        boolean strung = false;
        if (g.getItem() instanceof GuitarItem gi) {
            if (gi.entry() != null && gi.entry().colors().length > 0) color = gi.entry().colors()[0];
            strung = gi.isLegacy() || g.has(ModRegistry.STRINGS.get());
        }
        var strap = g.get(ModRegistry.STRAP.get());
        RecorderSkin.Skin skin = RecorderSkin.capture(mc);
        return new TrackRecorder.Look(id, color, strap == null ? -1 : strap.getId(), strung, skin.png(), skin.textures(), skin.slim());
    }
}
