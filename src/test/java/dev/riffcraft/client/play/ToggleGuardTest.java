package dev.riffcraft.client.play;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ToggleGuardTest {
    @Test
    void holdingUseDoesNotFlicker() {
        ToggleGuard g = new ToggleGuard();
        assertTrue(g.accept(100));
        assertFalse(g.accept(104));   // 按住右键：原版每 4 tick 重复触发
        assertFalse(g.accept(108));
        assertTrue(g.accept(111));    // 隔了 10 tick 以上才算新的一次
    }

    @Test
    void sneakStopsOnlyOnFreshPress() {
        ToggleGuard g = new ToggleGuard();
        assertFalse(g.sneakPressed(true));   // 开始演奏时已经在潜行：不算
        assertFalse(g.sneakPressed(true));
        assertFalse(g.sneakPressed(false));
        assertTrue(g.sneakPressed(true));    // 松开后再按下：停止
    }
}
