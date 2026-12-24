package dev.riffcraft.audio;

import dev.riffcraft.api.AudioTap;
import dev.riffcraft.api.PedalDefinition;
import dev.riffcraft.audio.dsp.AcousticBody;
import dev.riffcraft.audio.dsp.PickupVoice;
import dev.riffcraft.jam.client.LiveCapture;
import dev.riffcraft.jam.client.PcmRing;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** 游戏的"主音量 / 唱片机"滑块只影响自己听到的，不影响录音和别人听到的。 */
class ListenVolumeTest {
    private static final int N = 128;

    private static ChainConfig gains(float l, float r) {
        return new ChainConfig(new PedalDefinition[0], new boolean[0], new float[0][], false, new float[6], 0, l, r);
    }

    /** 一块 0.5 的信号经 deliver 交给采集，返回写进环里的峰值。 */
    private static float capturedPeak(ChainConfig c) {
        PcmRing ring = new PcmRing(1024);
        LiveCapture cap = new LiveCapture(ring);
        cap.setArmed(true);
        float[] buf = new float[N];
        Arrays.fill(buf, 0.5f);
        ChainRunner.deliver(cap, c, buf, N, 1f, 48000f);
        float[] out = new float[N];
        assertEquals(N, ring.read(out, 0, N));
        float p = 0;
        for (float v : out) p = Math.max(p, Math.abs(v));
        return p;
    }

    @Test void mutedGameStillRecordsAndSends() {
        assertEquals(0.5f, capturedPeak(gains(1f, 1f).withListenVolume(0f)));
    }

    @Test void unpluggedElectricGuitarStaysSilent() {
        assertEquals(0f, capturedPeak(gains(0f, 0f).withListenVolume(1f)));
    }

    /** 附属模组的监听照旧拿到"增益 × 游戏音量 × 输出音量"，和自己听到的一致。 */
    @Test void addonTapAndMonitorKeepAllVolumes() {
        ChainConfig c = gains(0.8f, 0.4f).withListenVolume(0.5f);
        float[] got = new float[2];
        AudioTap addon = (mono, frames, l, r, sr) -> { got[0] = l; got[1] = r; };
        ChainRunner.deliver(addon, c, new float[N], N, 0.5f, 48000f);
        assertEquals(0.2f, got[0], 1e-6f);
        assertEquals(0.1f, got[1], 1e-6f);
        assertEquals(0.2f, c.monitorLeft(0.5f), 1e-6f);
        assertEquals(0.1f, c.monitorRight(0.5f), 1e-6f);
    }

    @Test void copiesKeepListenVolume() {
        assertEquals(1f, ChainConfig.DRY.listenVolume());
        ChainConfig c = gains(1f, 1f).withListenVolume(0.3f)
                .withPickups(PickupVoice.SINGLE, PickupVoice.PIEZO).withBody(AcousticBody.Type.JUMBO);
        assertEquals(0.3f, c.listenVolume());
        assertEquals(AcousticBody.Type.JUMBO, c.withListenVolume(0f).bodyType());
    }
}
