package dev.riffcraft.audio.io.wasapi;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 主引擎（WasapiBackend 共享低延迟）和远程混音输出（WasapiRemoteStream）在同一个端点上：引擎周期是端点共用的，
 * 谁先开都不能让另一个被降级（假绑定层按真 WASAPI 的规则锁引擎周期）。
 */
class EnginePeriodSharingTest {
    private final FakeWasapi fake = new FakeWasapi();
    private final WasapiRemoteStream remote = new WasapiRemoteStream(fake);
    private WasapiBackend engine;

    { fake.enginePeriodLocking = true; }

    private void openEngine(int block) throws Exception {
        engine = new WasapiBackend(fake, 2000, 500);
        // 输出是系统默认设备 → 渲染不独占，走共享低延迟
        engine.open(new WasapiBackend.Options("", "", block, 0, true, "", false));
    }

    @AfterEach void tearDown() {
        if (engine != null) engine.close();
        remote.close();
        assertEquals(0, fake.totalLive(), fake.balance());
    }

    @Test void engineFirstThenRemoteJoinsTheEnginePeriod() throws Exception {
        openEngine(256);   // sharedLow(48, 128, 480, 256) = 272
        assertEquals(WasapiMode.SHARED_LOW, engine.renderMode());
        assertEquals(272, engine.periodFrames());
        remote.open("", true, 128);   // 玩家后来改了块大小也一样：跟当前引擎周期，不另定
        assertEquals(WasapiMode.SHARED_LOW, remote.mode());
        assertEquals(272, remote.periodFrames());
        assertFalse(fake.calls.stream().anyMatch(c -> c.startsWith("Locked:")), fake.calls.toString());
    }

    @Test void remoteFirstWithTheSameBlockLeavesTheEngineItsPeriod() throws Exception {
        remote.open("", true, 128);
        assertEquals(128, remote.periodFrames(), "the period the engine would pick for block 128");
        openEngine(128);
        assertEquals(WasapiMode.SHARED_LOW, engine.renderMode());
        assertEquals(128, engine.periodFrames());
        assertFalse(fake.calls.stream().anyMatch(c -> c.startsWith("Locked:")), fake.calls.toString());
    }

    @Test void engineRetriesWithTheLockedPeriodInsteadOfFallingToPlainShared() throws Exception {
        remote.open("", true, 128);   // 端点锁在 128
        openEngine(256);              // 要 272 → LOCKED → 用 128 重试
        assertTrue(fake.calls.contains("Locked:render:272"), fake.calls.toString());
        assertEquals(WasapiMode.SHARED_LOW, engine.renderMode(), engine.modeSummary());
        assertEquals(128, engine.periodFrames());
    }
}
