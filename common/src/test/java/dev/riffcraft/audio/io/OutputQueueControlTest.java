package dev.riffcraft.audio.io;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 模拟 Windows 上的 OpenAL Soft（WASAPI）：采集每 10 ms 一阵 480 帧，引擎把它切成 128 帧的块逐块写；
 * 混音器每个周期一口气从队列取走 updateFrames 帧，队列不够就把剩下的取完、声源停下（下一次写时发现 → 重启）。
 */
class OutputQueueControlTest {
    private static final int SR = 48000, BLOCK = 128, SECONDS = 10;

    record Result(long drops, long restarts, long trims, int maxQueued) {}

    static Result simulate(OutputQueuePolicy policy, int buffers, int captureBurst, int updateFrames,
                           int captureOffset, int mixOffset, int jitter, long seed) {
        return simulate(policy, buffers, captureBurst, captureBurst, updateFrames, captureOffset, mixOffset, jitter, seed);
    }

    /** 按帧推进的模拟。captureOffset/mixOffset 是两边的相位（帧），jitter 是每阵采集到达时间的随机抖动（帧，±）。 */
    /** capturePeriod：两阵采集之间的帧数（等于 captureBurst 时两边时钟一致；小一点 = 采集时钟快，模拟漂移）。 */
    static Result simulate(OutputQueuePolicy policy, int buffers, int captureBurst, int capturePeriod, int updateFrames,
                           int captureOffset, int mixOffset, int jitter, long seed) {
        OutputQueueControl ctl = new OutputQueueControl(policy, SR / BLOCK);
        Random rnd = new Random(seed);
        ArrayDeque<int[]> queue = new ArrayDeque<>();   // 每块剩余未播的帧数
        int free = buffers, ring = 0, maxQueued = 0;
        boolean playing = false, stoppedAfterPlay = false;
        long nextCap = captureOffset, nextMix = mixOffset;
        long capBase = captureOffset;
        for (long t = 0; t < (long) SR * SECONDS; t++) {
            if (t == nextCap) {
                ring += captureBurst;
                while (ring >= BLOCK) {   // 引擎 readBlock 一块就 writeBlock 一块
                    ring -= BLOCK;
                    boolean underran = stoppedAfterPlay;
                    stoppedAfterPlay = false;   // 后端在这里 rewind 回初始状态
                    OutputQueueControl.Action a = ctl.onBlock(playing, underran, queue.size(), free > 0);
                    if (a == OutputQueueControl.Action.DROP) continue;
                    free--;
                    queue.add(new int[]{BLOCK});
                    maxQueued = Math.max(maxQueued, queue.size());
                    if (a == OutputQueueControl.Action.QUEUE_AND_PLAY) playing = true;
                }
                capBase += capturePeriod;
                nextCap = capBase + (jitter > 0 ? rnd.nextInt(2 * jitter + 1) - jitter : 0);
                if (nextCap <= t) nextCap = t + 1;
            }
            if (t == nextMix) {
                if (playing) {
                    int need = updateFrames;
                    while (need > 0 && !queue.isEmpty()) {
                        int[] b = queue.peek();
                        int k = Math.min(need, b[0]);
                        b[0] -= k;
                        need -= k;
                        if (b[0] == 0) { queue.poll(); free++; }
                    }
                    if (need > 0) { playing = false; stoppedAfterPlay = true; }   // 队列取空：声源停了
                }
                nextMix += updateFrames;
            }
        }
        return new Result(ctl.drops(), ctl.restarts(), ctl.trims(), maxQueued);
    }

    @Test
    void windows480_newPolicy_noDropsNoRestarts_atEveryPhase() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(480, BLOCK);
        for (int phase = 0; phase < 480; phase += 7) {
            Result r = simulate(p, p.buffersNeeded(), 480, 480, 0, phase, 0, 1);
            assertEquals(0, r.drops(), "drops at phase " + phase);
            assertEquals(0, r.restarts(), "restarts at phase " + phase);
            assertTrue(r.maxQueued() < p.maxBlocks());
        }
    }

    @Test
    void windows480_oldPolicy_dropsAndRestartsConstantly() {
        Result r = simulate(OutputQueuePolicy.LEGACY, 6, 480, 480, 0, 240, 0, 1);
        assertTrue(r.drops() > 100 || r.restarts() > 100, "old policy should fail: " + r);
    }

    @Test
    void windows1024Mix_with480Capture_noDropsNoRestarts() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(1024, BLOCK);
        for (int phase = 0; phase < 1024; phase += 31) {
            Result r = simulate(p, p.buffersNeeded(), 480, 1024, 0, phase, 0, 1);
            // 480 和 1024 不同步：两边的阵在每 7.5 次混音里会对上一次，第一次对上时目标可能长一块，之后不再断
            assertEquals(0, r.drops(), "drops at phase " + phase + " " + r);
            assertTrue(r.restarts() <= 1, "restarts at phase " + phase + " " + r);
        }
    }

    @Test
    void windows480_captureJitter_convergesWithoutDrops() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(480, BLOCK);
        for (long seed = 1; seed <= 5; seed++) {
            // 采集和混音几乎同时到、先后随机颠倒（±1 ms）：最坏的相位
            Result r = simulate(p, p.buffersNeeded(), 480, 480, 0, 0, 48, seed);
            assertEquals(0, r.drops(), "seed " + seed + " " + r);
            assertTrue(r.restarts() <= p.grownCeiling() - p.targetBlocks(), "seed " + seed + " " + r);
        }
    }

    @Test
    void captureClockFast_backlogIsTrimmed_latencyStaysBounded() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(480, BLOCK);
        // 采集时钟快 0.2%（远大于真实漂移，10 秒内攒出约 7 块积压）：靠修剪丢块，不撞上限、不断流
        Result r = simulate(p, p.buffersNeeded(), 480, 479, 480, 0, 240, 0, 1);
        assertTrue(r.trims() > 0, r.toString());
        assertEquals(r.trims(), r.drops(), r.toString());
        assertEquals(0, r.restarts(), r.toString());
        assertTrue(r.maxQueued() < p.maxBlocks(), r.toString());
    }

    @Test
    void macLike128_unchangedBehaviour() {
        OutputQueuePolicy p = OutputQueuePolicy.forDevice(128, BLOCK);
        for (int phase = 0; phase < 128; phase += 5) {
            Result r = simulate(p, p.buffersNeeded(), 128, 128, 0, phase, 0, 1);
            assertEquals(0, r.drops());
            assertEquals(0, r.restarts());
        }
    }

    @Test
    void counts_dropsAndUnderruns_andFadesFirstBlockOnly() {
        OutputQueueControl c = new OutputQueueControl(OutputQueuePolicy.forDevice(128, BLOCK), 1000);   // target 2, max 5
        assertEquals(OutputQueueControl.Action.QUEUE, c.onBlock(false, false, 0, true));
        assertTrue(c.fadeIn());
        assertEquals(OutputQueueControl.Action.QUEUE_AND_PLAY, c.onBlock(false, false, 1, true));
        assertFalse(c.fadeIn());
        assertEquals(OutputQueueControl.Action.DROP, c.onBlock(true, false, 5, true));
        assertEquals(OutputQueueControl.Action.DROP, c.onBlock(true, false, 1, false));
        assertEquals(2, c.drops());
        c.onBlock(false, true, 0, true);
        assertEquals(1, c.restarts());
        assertEquals(3, c.policy().targetBlocks());
    }

    @Test
    void retuneKeepsGrowthCountersAndWindow() {
        OutputQueueControl c = new OutputQueueControl(OutputQueuePolicy.forDevice(480, 128), 375);
        c.onBlock(false, true, 0, true);
        c.onBlock(false, true, 0, true);
        c.onBlock(true, false, 20, true);   // 撞上限丢一块
        assertEquals(7, c.policy().targetBlocks());
        c.retune(OutputQueuePolicy.forDevice(512, 128));   // 学到稍大的周期：基础目标 5，长出来的 7 要保留
        assertEquals(7, c.policy().targetBlocks());
        assertEquals(2, c.restarts());
        assertEquals(1, c.drops());
        c.retune(OutputQueuePolicy.forDevice(1024, 128));  // 新基础目标更大：用新的
        assertEquals(9, c.policy().targetBlocks());
    }
}
