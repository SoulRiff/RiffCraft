package dev.riffcraft.jam.record;

import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.client.SignalScan;
import dev.riffcraft.client.render.GuitarPose;
import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.net.SongPayloads.ArmState;
import dev.riffcraft.jam.net.SongPayloads.DeskLink;
import dev.riffcraft.jam.net.SongPayloads.LinkOp;
import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.SongCommand;
import dev.riffcraft.platform.Platform;
import dev.riffcraft.signal.SignalGraph;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/**
 * 客户端的"接入录音台"流程（仅客户端；由 {@code ClientHooks} 每 tick 调用）：
 * 每 2 秒自己扫一遍信号链（不管有没有在弹），链终点是录音台就发心跳，从有到无发一次断开；
 * 记着服务器发来的预留位状态；在绿点下"上一 tick 没在弹、这一 tick 在弹"就发开录命令。
 */
public final class ArmClient {
    private ArmClient() {}

    /** 心跳间隔（服务器 5 秒没收到就当断开）。 */
    public static final long HEARTBEAT_MS = 2000;

    private static volatile ArmState arm = ArmState.NONE;
    private static volatile Optional<BlockPos> linked = Optional.empty();
    private static long lastBeatMs = Long.MIN_VALUE;
    private static boolean wasPlaying;

    /** 绿点下刚开始弹才开录（纯函数）。 */
    public static boolean shouldStartTake(boolean wasPlaying, boolean playing, ArmDot.State st) {
        return !wasPlaying && playing && st == ArmDot.State.READY;
    }

    /** 这一次扫描要发什么：有终点发心跳，从有到无发一次断开，其余不发（纯函数）。 */
    public static LinkOp linkOp(Optional<BlockPos> before, Optional<BlockPos> now) {
        if (now.isPresent()) return LinkOp.HEARTBEAT;
        return before.isPresent() ? LinkOp.DISCONNECT : null;
    }

    /** 服务器推来的自己的预留位状态（{@code SongClientSink.onArmState}）。 */
    public static void onArmState(ArmState s) { arm = s; }

    public static ArmState arm() { return arm; }

    /** 本机最近一次扫描里链终点的录音台；面板据此判断"是否已接入这台"。 */
    public static Optional<BlockPos> linkedDesk() { return linked; }

    /**
     * host 这台主机的音箱要不要不按距离衰减（纯函数）：本机玩家的信号链终点就是这台（{@link #linkedDesk}）、
     * 预留位也在这台（{@code ArmState.pos}），并且 HUD 点处于绿点 / 预备拍 / 录音中（可录音或录音中）。
     * 别的台、没接线、等别人录（WAITING）、上传中都不算。
     */
    public static boolean unattenuatedAt(BlockPos host, Optional<BlockPos> linked, ArmState arm, ArmDot.State dot) {
        return linked.isPresent() && linked.get().equals(host) && arm.reserved() && arm.pos().equals(host)
                && (dot == ArmDot.State.READY || dot == ArmDot.State.COUNT_IN || dot == ArmDot.State.RECORDING);
    }

    /** 本机此刻对 host 这台是否不衰减（主线程）。 */
    public static boolean unattenuatedAt(BlockPos host) {
        return unattenuatedAt(host, linked, arm, dot());
    }

    /** HUD 点当前状态。 */
    public static ArmDot.State dot() {
        Player me = Minecraft.getInstance().player;
        if (me == null) return ArmDot.State.NONE;
        ArmState s = arm;
        return ArmDot.of(s, s.reserved() ? DeskStates.CLIENT.get(s.pos()) : null, me.getUUID(),
                s.reserved() && RecordClient.uploadProgress(s.pos()) >= 0);
    }

    public static void onLogin() { reset(); }

    public static void onLogout() { reset(); }

    private static void reset() {
        arm = ArmState.NONE;
        linked = Optional.empty();
        lastBeatMs = Long.MIN_VALUE;
        wasPlaying = false;
    }

    public static void onTick() {
        Minecraft mc = Minecraft.getInstance();
        Player me = mc.player;
        if (me == null || mc.level == null) {
            reset();
            return;
        }
        long now = DeskClient.nowMs();
        if (lastBeatMs == Long.MIN_VALUE || now - lastBeatMs >= HEARTBEAT_MS) {
            lastBeatMs = now;
            ItemStack guitar = GuitarPose.guitarStack(me);
            Optional<BlockPos> desk = Optional.empty();
            if (!guitar.isEmpty() && SignalScan.scan(me, guitar) instanceof SignalGraph.Ok ok) {
                desk = ok.desk().map(n -> BlockPos.of(n.id()));
            }
            LinkOp op = linkOp(linked, desk);
            // 断开要发给之前接入的那台
            BlockPos target = desk.orElse(linked.orElse(null));
            linked = desk;
            if (op != null && target != null) sendLink(target, op);
        }
        boolean playing = ClientAudio.isPlaying();
        if (shouldStartTake(wasPlaying, playing, dot())) {
            RecordClient.noteRecordRequested();
            var net = Platform.get().network();
            if (net.serverAccepts(SongCommand.TYPE)) {
                net.sendToServer(new SongCommand(arm.pos(), Op.RECORD, null, 0, 0, 0f, false, ""));
            }
        }
        wasPlaying = playing;
    }

    /** 面板的"新建音轨" / "取消"。 */
    public static void sendLink(BlockPos pos, LinkOp op) {
        var net = Platform.get().network();
        if (net.serverAccepts(DeskLink.TYPE)) net.sendToServer(new DeskLink(pos, op));
    }
}
