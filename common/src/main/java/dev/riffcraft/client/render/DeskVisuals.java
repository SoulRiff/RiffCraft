package dev.riffcraft.client.render;

import dev.riffcraft.jam.net.SongPayloads.RecPhase;

import java.util.Arrays;

/**
 * 录音台模型上会动的部分（纯逻辑，{@link RecordingDeskRenderer} 每帧算一次）：
 * <ul>
 * <li>recBlinkOn：预备拍里 REC 红灯按拍闪（每拍前一半亮）；录音中的常亮由方块状态 rec=recording 负责，这里为 false。</li>
 * <li>amberOn：上传中琥珀灯 2 Hz 闪（亮 250 ms、灭 250 ms）。</li>
 * <li>reelDeg：磁带轴角度，在放或在录时 0.5 转/秒，两个轴同角度；停着为 0。</li>
 * <li>meterSegments：6 条电平表（第 1–4 轨 + L + R）各亮几段（0–8，5 绿 2 黄 1 红）。</li>
 * </ul>
 * 所有相位只由"同步的服务器时刻 − 开始时刻"决定，所以先在场的和后来的玩家看到的一样（Review Focus 5）。
 */
public record DeskVisuals(boolean recBlinkOn, boolean amberOn, float reelDeg, int[] meterSegments) {
    /** 电平表条数：第 1–4 轨 + 左右总线。 */
    public static final int METERS = 6;
    /** 每条电平表的段数（5 绿、2 黄、1 红）。 */
    public static final int SEGMENTS = 8, GREEN = 5, YELLOW = 2;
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

        int[] seg = new int[METERS];
        if (meters != null) for (int i = 0; i < METERS && i < meters.length; i++) seg[i] = segments(meters[i]);
        return new DeskVisuals(rec, amber, reel, seg);
    }

    private static float reelDeg(long elapsedMs) {
        return Math.floorMod(elapsedMs, REEL_PERIOD_MS) / (float) REEL_PERIOD_MS * 360f;
    }

    /** 电平（线性峰值，1 = 0 dBFS）→ 亮几段：ceil(clamp((20·log10(level) + 48) / 48, 0, 1) · 8)；level ≤ 0（或 NaN）为 0。 */
    public static int segments(float level) {
        if (!(level > 0f)) return 0;
        double frac = (20 * Math.log10(level) - FLOOR_DB) / -FLOOR_DB;
        return (int) Math.ceil(Math.max(0, Math.min(1, frac)) * SEGMENTS);
    }

    /**
     * 8 段的读数 → 模型上一条表实际点亮的灯数。模型上的灯比 8 段细（生成器出的一条有 count 颗，yellowFrom 起黄、redFrom 起红），
     * 按颜色带分段线性对应：绿段落在绿灯里、黄段落在黄灯里、第 8 段点亮全部红灯，颜色和 5 绿 2 黄 1 红一致。
     */
    public static int leds(int segments, int count, int yellowFrom, int redFrom) {
        int s = Math.max(0, Math.min(SEGMENTS, segments));
        if (s <= GREEN) return (int) Math.floor(s * (double) yellowFrom / GREEN + 0.5);
        if (s <= GREEN + YELLOW) return yellowFrom + (int) Math.floor((s - GREEN) * (double) (redFrom - yellowFrom) / YELLOW + 0.5);
        return count;
    }

    // 记录里有数组：按内容比较（两台客户端同一时刻算出的画面要"完全相等"）
    @Override
    public boolean equals(Object o) {
        return o instanceof DeskVisuals v && v.recBlinkOn == recBlinkOn && v.amberOn == amberOn
                && Float.compare(v.reelDeg, reelDeg) == 0 && Arrays.equals(v.meterSegments, meterSegments);
    }

    @Override
    public int hashCode() {
        return ((Boolean.hashCode(recBlinkOn) * 31 + Boolean.hashCode(amberOn)) * 31 + Float.hashCode(reelDeg)) * 31
                + Arrays.hashCode(meterSegments);
    }

    @Override
    public String toString() {
        return "DeskVisuals[rec=" + recBlinkOn + ", amber=" + amberOn + ", reel=" + reelDeg + ", meters=" + Arrays.toString(meterSegments) + "]";
    }
}
