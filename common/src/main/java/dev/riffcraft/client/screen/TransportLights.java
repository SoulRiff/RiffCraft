package dev.riffcraft.client.screen;

import dev.riffcraft.jam.net.SongPayloads.RecPhase;

/**
 * 录音台界面走带键的亮法（纯逻辑，可测试）。面板贴图里 REC 是暗红键帽、PLAY 是灰键帽；这里决定界面要不要盖上亮的键帽：
 * <ul>
 * <li>REC：空闲 {@link Light#OFF}；录音中 {@link Light#ON}，光晕按同步时钟 1 秒一呼吸（{@link #recGlow}）；预备拍跟着
 *     拍子闪（拍子前半 ON，后半 DIM）；上传中 DIM。</li>
 * <li>PLAY：在放就 ON（绿），否则 OFF。</li>
 * </ul>
 */
public record TransportLights(Light rec, Light play, float recGlow) {
    public enum Light { OFF, DIM, ON }

    /** 录音中光晕呼吸一次的周期（毫秒）。 */
    public static final long PULSE_MS = 1000;
    /** 呼吸最暗时的光晕强度（不会完全灭，免得看起来像停了）。 */
    public static final float GLOW_MIN = 0.15f;

    /**
     * @param countInBeatOn 预备拍里这一拍的前半（{@code DeskVisuals.recBlinkOn}）
     * @param synced        时钟同步了没有；没同步就不呼吸，光晕常亮
     */
    public static TransportLights of(RecPhase phase, boolean countInBeatOn, boolean playing, boolean synced, long serverNow,
                                     long phaseStartedAtServerMs) {
        Light play = playing ? Light.ON : Light.OFF;
        return switch (phase) {
            case IDLE -> new TransportLights(Light.OFF, play, 0f);
            case COUNT_IN -> new TransportLights(countInBeatOn ? Light.ON : Light.DIM, play, countInBeatOn ? 1f : 0f);
            case UPLOADING -> new TransportLights(Light.DIM, play, 0f);
            case RECORDING -> {
                float glow = 1f;
                if (synced) {
                    double t = Math.floorMod(serverNow - phaseStartedAtServerMs, PULSE_MS) / (double) PULSE_MS;
                    glow = (float) (GLOW_MIN + (1 - GLOW_MIN) * (0.5 + 0.5 * Math.cos(2 * Math.PI * t)));
                }
                yield new TransportLights(Light.ON, play, glow);
            }
        };
    }
}
