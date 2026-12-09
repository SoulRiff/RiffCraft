package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PeriodPlanTest {
    @Test void exclusiveFirstAttemptUsesMinPeriod() {
        PeriodPlan p = PeriodPlan.exclusive(30000, 48000, 0); // 3 ms = 144 帧
        assertEquals(WasapiMode.EXCLUSIVE, p.mode());
        assertEquals(144, p.periodFrames());
        assertEquals(144, p.bufferFrames());
    }

    @Test void exclusiveHonoursRequestedBlockAsFloor() {
        assertEquals(256, PeriodPlan.exclusive(30000, 48000, 256).periodFrames());
        assertEquals(144, PeriodPlan.exclusive(30000, 48000, 100).periodFrames());
    }

    @Test void exclusiveRetryUsesAlignedFramesAndRoundsToNearest() {
        PeriodPlan p = PeriodPlan.exclusiveRetry(160, 48000);
        assertEquals(WasapiMode.EXCLUSIVE, p.mode());
        assertEquals(160, p.periodFrames());
        assertEquals(160, p.bufferFrames());
        assertEquals(33333L, p.periodHns());
        assertEquals(160, (int) Math.round(p.periodHns() * 48000 / 1e7));
    }

    @Test void sharedLowPeriodsAreMinPlusKFundamental() {
        PeriodPlan p = PeriodPlan.sharedLow(480, 480, 4800, 128, 48000);
        assertEquals(WasapiMode.SHARED_LOW, p.mode());
        assertEquals(480, p.periodFrames());
        assertEquals(960, PeriodPlan.sharedLow(480, 480, 4800, 700, 48000).periodFrames());
        assertEquals(128, PeriodPlan.sharedLow(64, 128, 1024, 0, 48000).periodFrames());
        assertEquals(144, PeriodPlan.sharedLow(32, 144, 1024, 0, 48000).periodFrames());
        assertEquals(176, PeriodPlan.sharedLow(32, 144, 1024, 150, 48000).periodFrames());
        assertEquals(176, PeriodPlan.sharedLow(32, 144, 200, 999, 48000).periodFrames());
        assertEquals(960, PeriodPlan.sharedLow(480, 480, 1000, 5000, 48000).periodFrames());
    }

    @Test void sharedLowBufferIsTwoPeriods() {
        PeriodPlan p = PeriodPlan.sharedLow(480, 480, 4800, 0, 48000);
        assertEquals(960, p.bufferFrames());
    }

    @Test void plainSharedUsesDefaultPeriod() {
        PeriodPlan p = PeriodPlan.shared(100000, 48000); // 10 ms
        assertEquals(WasapiMode.SHARED, p.mode());
        assertEquals(480, p.periodFrames());
        assertEquals(960, p.bufferFrames());
        assertEquals(441, PeriodPlan.shared(100000, 44100).periodFrames());
    }

    @Test void latencyEstimateIsInputPlusOutputPlusProcessing() {
        PeriodPlan p = PeriodPlan.exclusive(30000, 48000, 0); // 144 帧 = 3 ms
        // 输入 1 周期 + 输出 buffer(1 周期) + 处理 1 周期
        assertEquals(9.0, p.latencyMs(), 1e-6);
        PeriodPlan s = PeriodPlan.shared(100000, 48000); // 10 ms 周期，buffer 20 ms
        assertEquals(10.0 + 20.0 + 10.0, s.latencyMs(), 1e-6);
        assertEquals(10.0, s.inputMs(), 1e-6);
        assertEquals(20.0, s.outputMs(), 1e-6);
        assertEquals(10.0, s.processingMs(), 1e-6);
    }

    @Test void exclusiveBeatsSharedLowBeatsShared() {
        double ex = PeriodPlan.exclusive(30000, 48000, 0).latencyMs();
        double lo = PeriodPlan.sharedLow(128, 128, 4800, 0, 48000).latencyMs();
        double sh = PeriodPlan.shared(100000, 48000).latencyMs();
        assertTrue(ex < lo && lo < sh);
    }

    @Test void dispatchByMode() {
        assertEquals(WasapiMode.EXCLUSIVE,
                PeriodPlan.plan(WasapiMode.EXCLUSIVE, 48000, 100000, 30000, 480, 480, 4800, 0).mode());
        assertEquals(480, PeriodPlan.plan(WasapiMode.SHARED_LOW, 48000, 100000, 30000, 480, 480, 4800, 0).periodFrames());
        assertEquals(480, PeriodPlan.plan(WasapiMode.SHARED, 48000, 100000, 30000, 480, 480, 4800, 0).periodFrames());
        assertThrows(IllegalArgumentException.class,
                () -> PeriodPlan.plan(WasapiMode.OPENAL, 48000, 100000, 30000, 480, 480, 4800, 0));
    }
}
