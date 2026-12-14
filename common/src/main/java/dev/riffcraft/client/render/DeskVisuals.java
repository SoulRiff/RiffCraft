package dev.riffcraft.client.render;

import dev.riffcraft.jam.net.SongPayloads.RecPhase;

import java.util.Arrays;

/**
 * 录音台模型上会动的部分（纯逻辑，{@link RecordingDeskRenderer} 每帧算一次）：
 * <ul>
 * <li>recBlinkOn：预备拍里 REC 红灯按拍闪（每拍前一半亮）；录音中的常亮由方块状态 rec=recording 负责，这里为 false。</li>
 * <li>amberOn：上传中琥珀灯 2 Hz 闪（亮 250 ms、灭 250 ms）。</li>
 * <li>reelDeg：磁带轴角度，在放或在录时 0.5 转/秒，两个轴同角度；停着为 0。</li>
 * <li>meterFill：6 条电平表（第 1–4 轨 + L + R）各亮到哪儿（0–1，−48…0 dB 线性）；模型上一颗颗灯按它点亮
 *     （{@link #leds}），颜色带（绿 → 黄 → 红）由生成器写的 yellow_from / red_from 决定。</li>
 * </ul>
 * 所有相位只由"同步的服务器时刻 − 开始时刻"决定，所以先在场的和后来的玩家看到的一样（Review Focus 5）。
 */
public record DeskVisuals(boolean recBlinkOn, boolean amberOn, float reelDeg, float[] meterFill) {
    /** 电平表条数：第 1–4 轨 + 左右总线。 */
    public static final int METERS = 6;
    /** 电平表的量程：−48 dB 到 0 dB。 */
    public static final double FLOOR_DB = -48;
    /** 磁带轴转一圈的毫秒数（0.5 转/秒）。 */
    public static final long REEL_PERIOD_MS = 2000;
    /** 上传灯闪烁的周期和亮的时长（2 Hz）。 */
    public static final long AMBER_PERIOD_MS = 500, AMBER_ON_MS = 250;

    public static DeskVisuals of(RecPhase phase, long phaseStartedAtServerMs, boolean playing, long startedAtServerMs, int bpm,
                                 float[] meters, long serverNowMs) {
        long sincePhase = serverNowMs - phaseStartedAtServerMs;
        boolean phaseStarted = phaseStartedAtServerMs >= 0 && sincePhase >= 0;

        boolean rec = false;
        if (phase == RecPhase.COUNT_IN && phaseStarted && bpm > 0) {
            double beatMs = 60000.0 / bpm;
            double inBeat = sincePhase - Math.floor(sincePhase / beatMs) * beatMs;
            rec = inBeat < beatMs / 2;
        }
        boolean amber = phase == RecPhase.UPLOADING && phaseStarted && Math.floorMod(sincePhase, AMBER_PERIOD_MS) < AMBER_ON_MS;

        // 在录（预备拍里磁带已经走起来、录音中）但歌没在放时从阶段开始算
        boolean taping = phase == RecPhase.COUNT_IN || phase == RecPhase.RECORDING;
        float reel = 0f;
        if (playing && startedAtServerMs >= 0) reel = reelDeg(serverNowMs - startedAtServerMs);
        else if (taping && phaseStartedAtServerMs >= 0) reel = reelDeg(sincePhase);

        float[] fill = new float[METERS];
        if (meters != null) for (int i = 0; i < METERS && i < meters.length; i++) fill[i] = fill(meters[i]);
        return new DeskVisuals(rec, amber, reel, fill);
    }

    private static float reelDeg(long elapsedMs) {
        return Math.floorMod(elapsedMs, REEL_PERIOD_MS) / (float) REEL_PERIOD_MS * 360f;
    }

    /** 电平（线性峰值，1 = 0 dBFS）→ 表上亮到哪儿：clamp((20·log10(level) + 48) / 48, 0, 1)；level ≤ 0（或 NaN）为 0，−48 dB 以下为 0。 */
    public static float fill(float level) {
        if (!(level > 0f)) return 0f;
        double frac = (20 * Math.log10(level) - FLOOR_DB) / -FLOOR_DB;
        return (float) Math.max(0, Math.min(1, frac));
    }

    /** 一条有 count 颗灯的表点亮几颗：ceil(fill · count)，一颗颗平滑地走（量程内有声就至少亮第一颗）。 */
    public static int leds(float fill, int count) {
        if (!(fill > 0f)) return 0;
        return (int) Math.ceil(Math.min(1f, fill) * count);
    }

    // 记录里有数组：按内容比较（两台客户端同一时刻算出的画面要"完全相等"）
    @Override
    public boolean equals(Object o) {
        return o instanceof DeskVisuals v && v.recBlinkOn == recBlinkOn && v.amberOn == amberOn
                && Float.compare(v.reelDeg, reelDeg) == 0 && Arrays.equals(v.meterFill, meterFill);
    }

    @Override
    public int hashCode() {
        return ((Boolean.hashCode(recBlinkOn) * 31 + Boolean.hashCode(amberOn)) * 31 + Float.hashCode(reelDeg)) * 31
                + Arrays.hashCode(meterFill);
    }

    @Override
    public String toString() {
        return "DeskVisuals[rec=" + recBlinkOn + ", amber=" + amberOn + ", reel=" + reelDeg + ", meters=" + Arrays.toString(meterFill) + "]";
    }
}
