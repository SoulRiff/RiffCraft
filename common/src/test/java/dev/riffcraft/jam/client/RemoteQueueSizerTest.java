package dev.riffcraft.jam.client;

import dev.riffcraft.audio.io.OutputQueuePolicy;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 远程混音输出队列：用假设备模拟（时间单位 = 48 kHz 样本）。设备每 update 帧混一次、一口气取走 update 帧，不够就播空停下；
 * 输出线程每 ~2 ms（+ 调度抖动）醒一次，量一下设备取走了多少、把队列补到目标，断流后攒够目标再播。
 */
class RemoteQueueSizerTest {
    private static final int B = RemoteMix.BLOCK_FRAMES;
    private static final int PUMP = 96;   // 2 ms

    record Result(int underruns, int underrunsAfter5s, double meanAheadMs, int target, int maxTarget) {}

    interface Wake { int next(Random r); }

    /** legacy = 现在的写死策略：补满 4 块、排 2 块就播、不学。 */
    static Result sim(int trueUpdate, int reportedUpdate, Wake wake, int seconds, long seed, boolean legacy) {
        Random r = new Random(seed);
        RemoteQueueSizer s = new RemoteQueueSizer(reportedUpdate, B, 48000 / PUMP);
        int queued = 0, headPlayed = 0, underruns = 0, late = 0, maxTarget = 0;
        boolean playing = false, wasPlaying = false;
        long consumed = 0, lastConsumed = 0, nextPump = 0, aheadSum = 0, mixes = 0;
        long end = 48000L * seconds;
        for (long t = 0; t < end; t++) {
            if (t % trueUpdate == 0 && playing) {
                int avail = queued * B - headPlayed;
                aheadSum += avail;
                mixes++;
                if (avail >= trueUpdate) {
                    headPlayed += trueUpdate;
                    consumed += trueUpdate;
                    while (headPlayed >= B) { headPlayed -= B; queued--; }
                } else {
                    consumed += avail;
                    queued = 0;
                    headPlayed = 0;
                    playing = false;
                    underruns++;
                    if (t > 48000L * 5) late++;
                }
            }
            if (t == nextPump) {
                nextPump = t + wake.next(r);
                if (wasPlaying && !playing && !legacy) s.onUnderrun();
                if (playing && !legacy) s.onConsumed(consumed - lastConsumed);
                lastConsumed = consumed;
                int target = legacy ? 4 : s.target();
                maxTarget = Math.max(maxTarget, target);
                while (queued < target) queued++;
                if (!playing && (legacy ? queued >= 2 : s.readyToPlay(queued))) {
                    playing = true;
                    lastConsumed = consumed;
                }
                wasPlaying = playing;
            }
        }
        return new Result(underruns, late, mixes == 0 ? 0 : aheadSum / (double) mixes / 48.0, legacy ? 4 : s.target(), maxTarget);
    }

    static final Wake STEADY = r -> PUMP + r.nextInt(25);
    /** Windows 默认计时器：大部分 2 ms，偶尔被推到下一个 15.6 ms 节拍。 */
    static final Wake WINDOWS_TIMER = r -> r.nextInt(20) == 0 ? 750 : PUMP + r.nextInt(49);

    @Test void tenMsDevicePeriodKeepsTwoBlocksInsteadOfFour() {
        for (long seed = 1; seed <= 5; seed++) {
            Result now = sim(480, 480, STEADY, 60, seed, false);
            Result old = sim(480, 480, STEADY, 60, seed, true);
            assertEquals(0, now.underruns(), "seed " + seed + " " + now);
            assertEquals(2, now.target(), now.toString());
            assertTrue(now.meanAheadMs() + 15 < old.meanAheadMs(), "now " + now + " legacy " + old);
        }
    }

    @Test void learnsTheRealPeriodWhenRefreshIsIgnored() {
        Result r = sim(1024, 480, STEADY, 60, 7, false);   // 我们请求 10 ms，设备实际 1024 帧一混
        assertTrue(r.target() >= OutputQueuePolicy.forDevice(1024, B).targetBlocks(), r.toString());
        assertEquals(0, r.underrunsAfter5s(), r.toString());
        // 学的那几秒（登录后、还没人弹时输出的是静音）会断几次流，之后不再断
    }

    @Test void lateWakeupsOnTheWindowsTimerGrowTheQueueInsteadOfStuttering() {
        for (long seed = 1; seed <= 5; seed++) {
            Result r = sim(480, 480, WINDOWS_TIMER, 60, seed, false);
            assertEquals(0, r.underrunsAfter5s(), "seed " + seed + " " + r);
            assertTrue(r.target() >= 3, r.toString());
        }
    }

    @Test void honestLongPeriodIsUsedFromTheStart() {
        Result r = sim(1024, 1024, STEADY, 30, 3, false);
        assertEquals(0, r.underruns(), r.toString());
        assertEquals(OutputQueuePolicy.forDevice(1024, B).targetBlocks(), r.target());
    }

    @Test void onlyGrowsAndBuffersCoverTheCeiling() {
        RemoteQueueSizer s = new RemoteQueueSizer(480, B, 10);
        int t0 = s.target();
        for (int i = 0; i < 100; i++) s.onConsumed(10);   // 更短的周期不往小了学
        assertEquals(t0, s.target());
        for (int i = 0; i < 100; i++) s.onConsumed(1_000_000);   // 驱动报疯了：夹到 MAX_UPDATE_FRAMES
        for (int i = 0; i < 50; i++) s.onUnderrun();
        assertTrue(s.target() < RemoteQueueSizer.buffersNeeded(B), s.describe());
        assertEquals(OutputQueuePolicy.MAX_UPDATE_FRAMES, s.updateFrames());
    }

    @Test void underrunGrowsByOneBlockAndIsKeptAcrossARetune() {
        RemoteQueueSizer s = new RemoteQueueSizer(480, B, 4);
        s.onUnderrun();
        assertEquals(3, s.target());
        assertEquals(1, s.underruns());
        for (int i = 0; i < 4 * 3; i++) s.onConsumed(500);   // 学到 500 帧：基础目标 3，长出来的那块不丢
        assertTrue(s.target() >= 3, s.describe());
    }

    /** Mac 实测：ALC_REFRESH 报 45 Hz（≈ 1067 帧），设备实际 557 帧（44.1 kHz 下 512）一取：校准后按量到的来，少排一块，不断流。 */
    @Test void calibratesDownWhenRefreshOverstatesThePeriod() {
        for (long seed = 1; seed <= 5; seed++) {
            Result r = sim(557, 1067, STEADY, 60, seed, false);
            assertEquals(0, r.underruns(), "seed " + seed + " " + r);
            assertEquals(OutputQueuePolicy.forDevice(557 + 25, B).targetBlocks(), r.target(), r.toString());
            assertTrue(r.target() < OutputQueuePolicy.forDevice(1067, B).targetBlocks(), r.toString());
        }
    }

    @Test void noShrinkIfItUnderranDuringCalibration() {
        RemoteQueueSizer s = new RemoteQueueSizer(1067, B, 4);
        int t0 = s.target();
        s.onUnderrun();
        for (int i = 0; i < 12; i++) s.onConsumed(100);
        assertEquals(t0 + 1, s.target(), s.describe());
    }

    /** 输出线程自己被卡（30 ms）：最多加深到旧的 4 × 10 ms，不会比改之前更深；间隔正常的断流才继续加深。 */
    @Test void outputThreadStallsDeepenTheQueueOnlyUpToTheOldFixedDepth() {
        RemoteQueueSizer s = new RemoteQueueSizer(480, B, 4);
        assertEquals(2, s.target());
        for (int i = 0; i < 5; i++) s.onUnderrun(30 * 48);
        assertEquals(4, s.target(), s.describe());
        assertEquals(5, s.underruns());
        assertEquals(5, s.stalls());
        for (int i = 0; i < 24; i++) s.onConsumed(100);   // 加深过就不再往小了校准
        assertEquals(4, s.target(), s.describe());
        RemoteQueueSizer t = new RemoteQueueSizer(480, B, 4);
        t.onUnderrun(2 * 48);   // 间隔正常也断了：队列对设备太浅，加一块
        assertEquals(3, t.target(), t.describe());
        assertEquals(0, t.stalls());
    }

    /** 开头那一轮校准赶上登录卡顿（量到的一跳很大）：下一轮再缩。 */
    @Test void calibrationRetriesAfterAHitchyFirstRound() {
        RemoteQueueSizer s = new RemoteQueueSizer(1067, B, 4);
        s.onConsumed(3000);
        for (int i = 0; i < 11; i++) s.onConsumed(557);
        assertEquals(OutputQueuePolicy.forDevice(1067, B).targetBlocks(), s.target(), s.describe());
        for (int i = 0; i < 12; i++) s.onConsumed(557);
        assertEquals(OutputQueuePolicy.forDevice(557, B).targetBlocks(), s.target(), s.describe());
    }
}
