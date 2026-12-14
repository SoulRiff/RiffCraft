package dev.riffcraft.client.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 唱机的动画：唱盘角度只由同步的服务器时钟决定；唱臂在 800 ms 内 smoothstep 过渡。 */
class PlayerVisualsTest {
    private static final long T0 = 5_000_000L;   // 开始时刻（服务器毫秒）

    /** Review Focus 5：33⅓ 转/分 = 每转 1800 ms；两台客户端本机时间不同、服务器时间相同 → 角度相同。 */
    @Test void platterAngleFromServerClock() {
        assertEquals(0f, PlayerVisuals.platterDeg(T0, T0), 1e-4);
        assertEquals(90f, PlayerVisuals.platterDeg(T0, T0 + 450), 1e-4);
        assertEquals(180f, PlayerVisuals.platterDeg(T0, T0 + 900), 1e-4);
        assertEquals(0f, PlayerVisuals.platterDeg(T0, T0 + 1800), 1e-4, "one revolution");
        assertEquals(90f, PlayerVisuals.platterDeg(T0, T0 + 1800 * 1000 + 450), 1e-4, "after many revolutions");
        assertEquals(270f, PlayerVisuals.platterDeg(T0, T0 - 450), 1e-4, "before the start (400 ms lead): same formula, no jump");
        // 两台客户端：本机时钟差 7 秒，同步后的服务器时刻相同
        long clientA = 100_000, clientB = 107_000, offsetA = T0 + 1234 - clientA, offsetB = T0 + 1234 - clientB;
        assertEquals(PlayerVisuals.platterDeg(T0, clientA + offsetA), PlayerVisuals.platterDeg(T0, clientB + offsetB), 0f);
    }

    @Test void armSwingsOver800ms() {
        float rest = 0f, play = -32f;
        long c = 1000;
        assertEquals(rest, PlayerVisuals.armDeg(true, c, c, rest, play), 1e-4, "just started: still at rest");
        assertEquals(-16f, PlayerVisuals.armDeg(true, c, c + 400, rest, play), 1e-4, "half way at 400 ms");
        assertEquals(play, PlayerVisuals.armDeg(true, c, c + 800, rest, play), 1e-4);
        assertEquals(play, PlayerVisuals.armDeg(true, c, c + 60_000, rest, play), 1e-4);
        float early = PlayerVisuals.armDeg(true, c, c + 100, rest, play), late = PlayerVisuals.armDeg(true, c, c + 700, rest, play);
        assertTrue(early > -16f * 0.5f && late < -32f + 16f * 0.5f, "smoothstep: slow at both ends");
        // 停止：反向
        assertEquals(play, PlayerVisuals.armDeg(false, c, c, rest, play), 1e-4);
        assertEquals(-16f, PlayerVisuals.armDeg(false, c, c + 400, rest, play), 1e-4);
        assertEquals(rest, PlayerVisuals.armDeg(false, c, c + 800, rest, play), 1e-4);
        assertEquals(play, PlayerVisuals.armDeg(false, c, c - 5, rest, play), 1e-4, "clock went backwards: clamp to the start");
    }
}
