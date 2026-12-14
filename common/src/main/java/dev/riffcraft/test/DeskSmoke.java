package dev.riffcraft.test;

import dev.riffcraft.block.RecordingDeskBlock;
import dev.riffcraft.client.ClientAudio;
import dev.riffcraft.client.render.ProjectionRenderer;
import dev.riffcraft.jam.client.DeskClient;
import dev.riffcraft.jam.client.DeskStates;
import dev.riffcraft.jam.clock.ClockClient;
import dev.riffcraft.jam.net.SongPayloads.Op;
import dev.riffcraft.jam.net.SongPayloads.RecPhase;
import dev.riffcraft.jam.net.SongPayloads.SongCommand;
import dev.riffcraft.jam.net.SongPayloads.SongState;
import dev.riffcraft.jam.play.PlaybackClient;
import dev.riffcraft.jam.play.SongPlayback;
import dev.riffcraft.jam.record.RecordClient;
import dev.riffcraft.platform.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * J2 录音台自动冒烟（{@code -Driffcraft.test.desk=true}，配合 sender / loopback 角色）。只有 {@link TestConfig#ACTIVE}
 * 且 {@link TestConfig#deskSmoke()} 时才会被加载和调用，平时完全不动。
 * <p>流程（客户端主线程，每 tick 一次）：
 * <ol>
 * <li>等发送端钩子开始弹奏、时钟对上；在 8 格内找一台录音台（由测试脚本用 /setblock 放好）。</li>
 * <li>还没收到它的状态就右键它（和玩家一样：服务器给 /setblock 出来的录音台建歌、发状态），随后关掉面板。</li>
 * <li>歌里没有音轨且空闲：发一次"录音"（等于按面板上的录音键），等它录完、上传、出现在歌里。</li>
 * <li>有音轨后（这一次刚录的，或者重进世界前录的）：等回放下载解码好、投影状态和渲染出的投影都在，打
 *     {@code [rc-test] desk ok ...}，截一张图（游戏目录的 screenshots/），然后正常退出。</li>
 * </ol>
 * 超时（进世界后 {@link #TIMEOUT_TICKS}）打 {@code [rc-test] desk FAILED ...} 并退出。
 */
public final class DeskSmoke {
    private DeskSmoke() {}

    private static final Logger LOG = LoggerFactory.getLogger("RiffCraft");
    /** 找录音台的范围（格）。 */
    static final int SEARCH = 8;
    /** 进世界后最多等这么久（tick，约 3 分钟）。 */
    static final int TIMEOUT_TICKS = 20 * 180;
    /** 投影确认后再等这么久才截图，让脚本有时间把玩家传送到能看到投影的地方。 */
    static final int SHOT_DELAY_TICKS = 60;

    private static int ticks, okTick = -1, lastTracks = -1;
    private static BlockPos desk;
    private static boolean recordSent, done;
    private static RecPhase lastPhase;

    /** 每个客户端 tick（TestHooks.onClientTick 里，进了世界之后）。返回 true = 冒烟结束（成功或失败），该退出了。 */
    public static boolean tick(Minecraft mc) {
        if (done) return true;
        ticks++;
        if (ticks > TIMEOUT_TICKS) return finish("FAILED timeout desk=" + desk + " recordSent=" + recordSent
                + " tracks=" + lastTracks + " phase=" + lastPhase);
        if (!ClientAudio.isPlaying() || !ClockClient.SYNC.synced()) return false;
        if (desk == null) {
            if (ticks % 20 == 0) desk = findDesk(mc);
            if (desk != null) LOG.info("[rc-test] desk found at {}", desk);
            return false;
        }
        long now = DeskClient.nowMs();
        if (!DeskStates.CLIENT.fresh(desk, now)) {
            if (ticks % 40 == 0) interact(mc);
            return false;
        }
        if (mc.screen != null) mc.setScreen(null);   // 右键打开的面板：关掉，别挡着发送端钩子
        SongState st = DeskStates.CLIENT.get(desk);
        int tracks = st.song().tracks().size();
        if (st.phase() != lastPhase || tracks != lastTracks) {
            LOG.info("[rc-test] desk state phase={} tracks={} playing={}", st.phase(), tracks, st.song().startedAtServerMs() >= 0);
            lastPhase = st.phase();
            lastTracks = tracks;
        }
        if (tracks == 0) {
            if (!recordSent && st.phase() == RecPhase.IDLE) {
                RecordClient.noteRecordRequested();
                Platform.get().network().sendToServer(new SongCommand(desk, Op.RECORD, null, 0, 0, 0f, false, ""));
                recordSent = true;
                LOG.info("[rc-test] desk record requested (bpm={} bars={})", st.song().bpm(), st.song().bars());
            } else if (recordSent && st.phase() == RecPhase.IDLE && ticks % 200 == 0) {
                LOG.warn("[rc-test] desk back to idle with no track yet (take abandoned or upload pending)");
            }
            return false;
        }
        if (okTick < 0) {
            SongPlayback pb = PlaybackClient.PLAYBACKS.get(desk);
            int states = pb == null ? 0 : pb.projections(ClockClient.SYNC.serverNowMs(System.nanoTime())).size();
            int rendered = ProjectionRenderer.liveCount();
            if (states < tracks || rendered < 1) return false;
            okTick = ticks;
            LOG.info("[rc-test] desk ok tracks={} projectionStates={} renderedProjections={} recordedThisRun={}",
                    tracks, states, rendered, recordSent);
            return false;
        }
        if (ticks - okTick < SHOT_DELAY_TICKS) return false;
        Screenshot.grab(mc.gameDirectory, mc.getMainRenderTarget(), msg -> LOG.info("[rc-test] desk screenshot: {}", msg.getString()));
        return finish("done");
    }

    private static boolean finish(String why) {
        done = true;
        LOG.info("[rc-test] desk summary {}", why);
        return true;
    }

    /** 玩家周围 {@link #SEARCH} 格内最近的录音台（主格）。 */
    private static BlockPos findDesk(Minecraft mc) {
        BlockPos at = mc.player.blockPosition();
        BlockPos best = null;
        double bestD = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(at.offset(-SEARCH, -SEARCH, -SEARCH), at.offset(SEARCH, SEARCH, SEARCH))) {
            var s = mc.level.getBlockState(p);
            if (!(s.getBlock() instanceof RecordingDeskBlock) || s.getValue(RecordingDeskBlock.CELL) != 0) continue;   // 只认主格
            double d = p.distSqr(at);
            if (d < bestD) {
                bestD = d;
                best = p.immutable();
            }
        }
        return best;
    }

    /** 像玩家一样右键录音台（主手是拨片，拨片不处理对方块使用，交给录音台）。 */
    private static void interact(Minecraft mc) {
        if (mc.gameMode == null) return;
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(desk), Direction.UP, desk, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        LOG.info("[rc-test] desk right-clicked at {}", desk);
    }
}
