package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PeriodPlanTest {
    @Test void exclusiveUsesMinPeriodAligned() {
        // 3 ms = 30000 (100ns) @48k = 144 帧；对齐 nAlign=32 -> 160
        PeriodPlan p = PeriodPlan.exclusive(30000, 48000, 32);
        assertEquals(WasapiMode.EXCLUSIVE, p.mode());
        assertEquals(160, p.periodFrames());
        assertEquals(160, p.bufferFrames());
        assertEquals(0, p.periodFrames() % 32);
    }

    @Test void exclusiveAlreadyAlignedAndNoAlign() {
        assertEquals(144, PeriodPlan.exclusive(30000, 48000, 1).periodFrames());
        assertEquals(144, PeriodPlan.exclusive(30000, 48000, 0).periodFrames());
        assertEquals(144, PeriodPlan.exclusive(30000, 48000, 16).periodFrames()); // 144 = 9*16
        assertEquals(480, PeriodPlan.exclusive(100000, 48000, 8).periodFrames());
    }

    @Test void exclusiveDurationRoundTripsToAlignedFrames() {
        PeriodPlan p = PeriodPlan.exclusive(30000, 48000, 32);
        long hns = p.periodHns();
        // 160 帧 @48k = 33333.33 -> 向上取整，换回帧数仍为 160
        assertEquals(33334L, hns);
        assertEquals(160, (int) Math.round(hns * 48000 / 1e7));
    }

    @Test void sharedLowPicksSmallestMultipleOfFundamental() {
        // fundamental 480, min 480, max 4800 (10 ms)；请求 128 帧 -> 480
        PeriodPlan p = PeriodPlan.sharedLow(480, 480, 4800, 128, 48000);
        assertEquals(WasapiMode.SHARED_LOW, p.mode());
        assertEquals(480, p.periodFrames());
        // 请求 700 帧 -> 960
        assertEquals(960, PeriodPlan.sharedLow(480, 480, 4800, 700, 48000).periodFrames());
    }

    @Test void sharedLowRespectsMinAndMax() {
        // min 128 > fundamental 64 的情况下：不低于 min（取 fundamental 的倍数）
        assertEquals(128, PeriodPlan.sharedLow(64, 128, 1024, 0, 48000).periodFrames());
        // min 不是 fundamental 的整数倍 -> 向上取整到倍数
        assertEquals(160, PeriodPlan.sharedLow(32, 144, 1024, 0, 48000).periodFrames());
        // 请求过大 -> 不超过 max 内最大倍数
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
        PeriodPlan p = PeriodPlan.exclusive(30000, 48000, 1); // 144 帧 = 3 ms
        // 输入 1 周期 + 输出 buffer(1 周期) + 处理 1 周期
        assertEquals(9.0, p.latencyMs(), 1e-6);
        PeriodPlan s = PeriodPlan.shared(100000, 48000); // 10 ms 周期，buffer 20 ms
        assertEquals(10.0 + 20.0 + 10.0, s.latencyMs(), 1e-6);
        assertEquals(10.0, s.inputMs(), 1e-6);
        assertEquals(20.0, s.outputMs(), 1e-6);
        assertEquals(10.0, s.processingMs(), 1e-6);
    }

    @Test void exclusiveBeatsSharedLowBeatsShared() {
        double ex = PeriodPlan.exclusive(30000, 48000, 1).latencyMs();
        double lo = PeriodPlan.sharedLow(128, 128, 4800, 0, 48000).latencyMs();
        double sh = PeriodPlan.shared(100000, 48000).latencyMs();
        assertTrue(ex < lo && lo < sh);
    }

    @Test void dispatchByMode() {
        assertEquals(WasapiMode.EXCLUSIVE,
                PeriodPlan.plan(WasapiMode.EXCLUSIVE, 48000, 100000, 30000, 480, 480, 4800, 0, 32).mode());
        assertEquals(480, PeriodPlan.plan(WasapiMode.SHARED_LOW, 48000, 100000, 30000, 480, 480, 4800, 0, 32).periodFrames());
        assertEquals(480, PeriodPlan.plan(WasapiMode.SHARED, 48000, 100000, 30000, 480, 480, 4800, 0, 32).periodFrames());
        assertThrows(IllegalArgumentException.class,
                () -> PeriodPlan.plan(WasapiMode.OPENAL, 48000, 100000, 30000, 480, 480, 4800, 0, 32));
    }
}
